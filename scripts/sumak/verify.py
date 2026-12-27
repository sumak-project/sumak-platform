#!/usr/bin/env python3
"""`sumak up` phase `verify` (SCRUM-354): prove that every deployed workload works, after `smoke`; stdlib only.

Design: ports and adapters (hexagonal).
- Pure core: `plan_checks` builds the check list from the constants of deploy.py (no duplicated lists) and `run_verify`
  evaluates it with bounded retries. It knows nothing about kubectl, so it is tested with a fake probe.
- Port: `ClusterProbe` (typing.Protocol), the only thing the core needs from the cluster.
- Adapter: `KubectlProbe` implements the port with kubectl through the runner convention of access.py/up.py: the
  deployment state from `kubectl get deploy -o json` and the HTTP health through the API-server service proxy
  (`kubectl get --raw /api/v1/namespaces/<ns>/services/<svc>:<port>/proxy<path>`), because the images have no curl.

Each component yields one line `PASS|FAIL|NOT_RUN <component>: <reason>`. Any FAIL raises UpError. NOT_RUN is never
PASS: the authenticated end-to-end call stays NOT_RUN until a token source for QA is decided.
"""
from __future__ import annotations

import json
import logging
import re
import time
from typing import Callable, Dict, List, NamedTuple, Optional, Protocol, Sequence, Tuple

import access
import deploy
from access import Result, _log
from up import UpError

OPERATION = "verify"
HEALTH_PATH = "/health/ready"
HTTP_PORT = 8080
# Components that are not Spring services: Keycloak, Kafka and RabbitMQ only get a deployment-readiness check.
READINESS_ONLY = ("keycloak", "kafka", "rabbitmq")
NO_DEPLOYMENT = ("grpc-headless",)  # headless Service only; works-svc is not deployed in this sprint
AUTH_CHECK = "authenticated end-to-end call"
AUTH_REASON = "token source for QA not decided (admin has forced password change)"
_STATUS_BY_REASON = {"ServiceUnavailable": 503, "NotFound": 404, "Forbidden": 403, "Unauthorized": 401,
                     "Timeout": 504, "InternalError": 500, "BadRequest": 400}


class Check(NamedTuple):
    component: str
    namespace: str
    port: Optional[int] = None
    path: Optional[str] = None  # None: readiness of the deployment only


class ClusterProbe(Protocol):
    """Port: what the verification core needs from the cluster."""

    def deployment_ready(self, namespace: str, name: str) -> Tuple[int, int]:
        """(ready replicas, desired replicas); (0, 0) when the deployment does not exist."""

    def http_status(self, namespace: str, service: str, port: int, path: str) -> int:
        """HTTP status of GET path on the service, 0 when unreachable."""


def plan_checks(environment) -> List[Check]:
    """Pure: the checks for an environment, derived from the deploy.py constants."""
    namespace = "sumak-" + environment.name
    checks = []
    for component in deploy.PLATFORM + deploy.SERVICES + deploy.EDGE:
        if component in NO_DEPLOYMENT:
            continue
        if component in READINESS_ONLY:
            checks.append(Check(component, namespace))
        else:
            checks.append(Check(component, namespace, HTTP_PORT, HEALTH_PATH))
    return checks


def _evaluate(check: Check, probe: ClusterProbe) -> Tuple[bool, str]:
    ready, desired = probe.deployment_ready(check.namespace, check.component)
    if desired < 1 or ready < desired:
        return False, "deployment " + str(ready) + "/" + str(desired) + " ready"
    if check.path is None:
        return True, "deployment " + str(ready) + "/" + str(desired) + " ready"
    status = probe.http_status(check.namespace, check.component, check.port, check.path)
    if status != 200:
        return False, "GET " + check.path + " answered http " + str(status)
    return True, "deployment " + str(ready) + "/" + str(desired) + " ready, GET " + check.path + " http 200"


def run_verify(environment, probe: ClusterProbe, sleep: Callable[[float], None] = time.sleep,
               clock: Callable[[], float] = time.monotonic, timeout: float = 120.0,
               emit: Callable[[str], None] = print) -> int:
    """Evaluate every check with bounded backoff (as run_smoke); raise UpError when any component FAILs."""
    access.setup_logging()
    name = environment.name
    failed: List[str] = []
    for check in plan_checks(environment):
        started = clock()
        deadline, delay, attempt = started + timeout, 5.0, 0
        while True:
            attempt += 1
            ok, reason = _evaluate(check, probe)
            _log(logging.DEBUG, OPERATION, "probe", environment=name, component=check.component, attempt=attempt, ok=ok)
            if ok or clock() + delay > deadline:
                break
            sleep(delay)
            delay = min(delay * 2, 30.0)
        duration = int((clock() - started) * 1000)
        if ok:
            _log(logging.INFO, OPERATION, "component verified", environment=name, component=check.component,
                 attempts=attempt, duration_ms=duration)
            emit("PASS " + check.component + ": " + reason)
        else:
            failed.append(check.component)
            _log(logging.ERROR, OPERATION, "component failed", environment=name, component=check.component,
                 attempts=attempt, duration_ms=duration, error_code="verify_failed")
            emit("FAIL " + check.component + ": " + reason)
    _log(logging.WARNING, OPERATION, "authenticated check not run", environment=name, error_code="auth_not_run")
    emit("NOT_RUN " + AUTH_CHECK + ": " + AUTH_REASON)
    if failed:
        raise UpError("verify failed for " + ", ".join(failed) + " in " + name)
    _log(logging.INFO, OPERATION, "all deployed components verified", environment=name)
    return 0


class KubectlProbe:
    """Adapter: ClusterProbe through kubectl, no exec and no curl in the pods."""

    def __init__(self, runner: Callable[..., Result], env: Dict[str, str]):
        self._runner, self._env = runner, env

    def deployment_ready(self, namespace: str, name: str) -> Tuple[int, int]:
        res = self._runner(["kubectl", "-n", namespace, "get", "deploy", name, "-o", "json"], self._env, None)
        if res.returncode != 0:
            return 0, 0
        try:
            data = json.loads(res.stdout)
            return int(data.get("status", {}).get("readyReplicas") or 0), int(data.get("spec", {}).get("replicas") or 0)
        except (ValueError, AttributeError):
            return 0, 0

    def http_status(self, namespace: str, service: str, port: int, path: str) -> int:
        raw = "/api/v1/namespaces/" + namespace + "/services/" + service + ":" + str(port) + "/proxy" + path
        res = self._runner(["kubectl", "get", "--raw", raw], self._env, None)
        if res.returncode == 0:
            return 200
        text = res.stderr or ""
        match = re.search(r"\((\d{3})\)", text)
        if match:
            return int(match.group(1))
        for reason, status in _STATUS_BY_REASON.items():
            if reason in text:
                return status
        return 0


def run_verify_phase(environment, env: Dict[str, str], repo_root: str, runner: Callable[..., Result] = access.default_runner,
                     emit: Callable[[str], None] = print, sleep: Callable[[float], None] = time.sleep,
                     clock: Callable[[], float] = time.monotonic, **tunnel_kwargs) -> int:
    """Composition root: open the EKS access (as run_admin) and run the core with the kubectl adapter."""
    with access.terminate_on_signals(), access.eks_access(environment, repo_root, env, runner, **tunnel_kwargs) as eks:
        probe = KubectlProbe(runner, dict(env, KUBECONFIG=eks["kubeconfig"]))
        return run_verify(environment, probe, sleep=sleep, clock=clock, emit=emit)
