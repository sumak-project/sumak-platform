#!/usr/bin/env python3
"""Private access to an environment through its SSM bastion (SCRUM-289); Python>=3.9 stdlib only.

Context managers open an `aws ssm start-session` port forward (AWS-StartPortForwardingSessionToRemoteHost)
from a FREE local port (chosen dynamically, no fixed ports) to the private EKS API endpoint or to the RDS
instance, wait until the local port answers, and ALWAYS close it (normal exit, exception, SIGINT/SIGTERM).
The kubeconfig is written only under <repo>/.sumak/kube/<env>/config (0600, no tokens: the user entry
calls `aws eks get-token`), pointing at the tunnel with --tls-server-name set to the real API host.

Logging: one JSON line per event, same scheme as terraform.py/images.py (level, service, operation, message,
error_code...); never secrets, secret ARNs or the hosts of secrets.
"""
from __future__ import annotations

import contextlib
import json
import logging
import os
import re
import signal
import socket
import stat
import subprocess
import sys
import tempfile
import time
import uuid
from datetime import datetime, timezone
from typing import Callable, Dict, Iterator, List, NamedTuple, Optional, Sequence

try:
    from opentelemetry import metrics, trace
except ImportError:  # Standalone operator CLI supports a stdlib-only runtime.
    trace = None

REGION = "us-east-1"
LOG = logging.getLogger("sumak.access")
TUNNEL_DOCUMENT = "AWS-StartPortForwardingSessionToRemoteHost"
TUNNEL_ATTEMPTS = 3
READY_TIMEOUT_S = 120.0


def valid_web_origin(value: str, environment: str = "qa") -> bool:
    """Only the exact HTTPS origin of `environment` is suitable for redirects and issuer binding.

    The first label must be the environment token (`qa.example.org`) or end with it plus optional digits
    (`alomotolenninqa1.example.org`); a bare registrable domain, a port, a path or uppercase are rejected.
    """
    label = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
    operation = environment + ".oidc.origin"
    span = trace.get_tracer("sumak.cli").start_as_current_span(operation) if trace else contextlib.nullcontext()
    with span as active:
        valid = False
        if isinstance(value, str) and len(value) <= 261 and environment in ("qa", "prod"):
            first = re.escape(environment)
            valid = bool(re.fullmatch(rf"https://(?=[a-z0-9-]*{first}[0-9]*\.){label}(?:\.{label})+", value))
        ctx = active.get_span_context() if active else None
        if trace:
            metrics.get_meter("sumak.cli").create_counter(operation).add(1, {"valid": valid})
        _log(logging.INFO if valid else logging.WARN, operation,
             environment.upper() + (" browser origin validated" if valid else " browser origin rejected"),
             timestamp=datetime.now(timezone.utc).isoformat(), environment=environment,
             version=os.getenv("APP_VERSION", "unknown"), correlation_id=str(uuid.uuid4()),
             trace_id=f"{ctx.trace_id:032x}" if ctx and ctx.is_valid else None,
             span_id=f"{ctx.span_id:016x}" if ctx and ctx.is_valid else None)
        return valid


def valid_qa_origin(value: str) -> bool:
    return valid_web_origin(value, "qa")


def _log(level: int, operation: str, message: str, **fields) -> None:
    """One JSON log line (level, service, operation, message, error_code...); never secrets."""
    if LOG.isEnabledFor(level):
        rec = {"level": {logging.WARNING: "WARN"}.get(level, logging.getLevelName(level)), "service": "sumak-cli",
               "operation": operation, "message": message}
        rec.update(fields)
        LOG.log(level, json.dumps(rec, sort_keys=True))


def setup_logging() -> None:
    if not LOG.handlers:
        h = logging.StreamHandler(sys.stderr)
        h.setFormatter(logging.Formatter("%(message)s"))
        LOG.addHandler(h)
        LOG.propagate = False
    LOG.setLevel(logging.DEBUG if os.environ.get("SUMAK_LOG_LEVEL", "").upper() == "DEBUG" else logging.INFO)


class AccessError(Exception):
    """Fatal access error (discovery or tunnel)."""


class Result(NamedTuple):
    returncode: int
    stdout: str
    stderr: str


Runner = Callable[..., Result]


STDIN_URI = "file:///dev/stdin"
MOUNTINFO = "/proc/self/mountinfo"


def _filesystem_type(path: str) -> str:
    """Type of the filesystem holding `path`: the deepest mount point wins, and a later mount hides an earlier one."""
    best, fstype = 0, ""
    with open(MOUNTINFO, encoding="utf-8") as mounts:
        for row in mounts:
            mount = row.split()[4]
            if (path == mount or path.startswith(mount.rstrip("/") + "/")) and len(mount) >= best:
                best, fstype = len(mount), row.split(" - ", 1)[1].split()[0]
    return fstype


def _is_private_tmpfs(path: str) -> bool:
    try:
        info = os.stat(path)
        return (os.path.realpath(path) == path and stat.S_ISDIR(info.st_mode) and info.st_uid == os.getuid()
                and not stat.S_IMODE(info.st_mode) & 0o077 and os.access(path, os.W_OK | os.X_OK)
                and _filesystem_type(path) == "tmpfs")
    except (OSError, IndexError):
        return False


def private_tmpfs() -> Optional[str]:
    """A memory-backed directory that only this user can reach (XDG_RUNTIME_DIR, else the temp directory), or None."""
    for path in (os.environ.get("XDG_RUNTIME_DIR"), tempfile.gettempdir()):
        if path and _is_private_tmpfs(path):
            return path
    return None


def production_tmpfs() -> str:
    """Require a private memory directory; never use a disk fallback."""
    _log(logging.DEBUG, "prod_tmpfs", "checking private workspace filesystem")
    path = private_tmpfs()
    if path:
        return path
    _log(logging.ERROR, "prod_tmpfs", "verified tmpfs unavailable", error_code="tmpfs_required")
    raise AccessError("PROD requires a private tmpfs directory (XDG_RUNTIME_DIR or TMPDIR, mode 0700)")


def default_runner(argv: List[str], env: Dict[str, str], stdin_text: Optional[str] = None) -> Result:
    prod = argv[:3] == ["aws", "--profile", "sumak-prod-core"]
    if (prod or argv[:3] == ["aws", "--profile", "sumak-qa"]) and stdin_text is not None and "--cli-input-json" in argv:
        index = argv.index("--cli-input-json") + 1
        if argv[index:index + 1] == [STDIN_URI]:
            # AWS CLI rejects non-regular files for JSON input. Never put the payload in argv.
            _log(logging.DEBUG, "aws_input", "using private CLI input")
            with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8",
                                             dir=production_tmpfs() if prod else None) as handle:
                handle.write(stdin_text)
                handle.flush()
                args = list(argv)
                args[index] = "file://" + handle.name
                return default_runner(args, env)
    c = subprocess.run(argv, env=env, input=stdin_text, stdin=None if stdin_text is not None else subprocess.DEVNULL,
                       capture_output=True, text=True, check=False)
    return Result(c.returncode, c.stdout or "", c.stderr or "")


def pick_free_port(sock_factory=socket.socket) -> int:
    """Ask the kernel for a free loopback port (bind to 0). Dynamic: never a fixed local port."""
    s = sock_factory(socket.AF_INET, socket.SOCK_STREAM)
    try:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])
    finally:
        s.close()


def port_answers(port: int, timeout: float = 1.0) -> bool:
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=timeout):
            return True
    except OSError:
        return False


# ---------------------------------------------------------------- discovery (read-only AWS lookups)

class Targets(NamedTuple):
    bastion_instance_id: str
    eks_host: str          # private API host name (no scheme)
    eks_ca_data: str       # base64 certificate authority (public)


def _aws(runner: Runner, env: Dict[str, str], profile: str, args: Sequence[str], what: str) -> dict:
    argv = ["aws", "--profile", profile, "--region", REGION, "--output", "json", *args]
    try:
        res = runner(argv, dict(env))
    except Exception:
        raise AccessError(what + ": failed to execute the AWS CLI")
    if res.returncode != 0:
        raise AccessError(what + ": AWS CLI exited with status " + str(res.returncode))
    try:
        payload = json.loads(res.stdout or "")
    except ValueError:
        raise AccessError(what + ": invalid JSON from the AWS CLI")
    if not isinstance(payload, dict):
        raise AccessError(what + ": unexpected JSON shape from the AWS CLI")
    return payload


def find_bastion(runner: Runner, env: Dict[str, str], profile: str, name_tag: str) -> str:
    payload = _aws(runner, env, profile, ["ec2", "describe-instances", "--filters", "Name=tag:Name,Values=" + name_tag,
                                          "Name=instance-state-name,Values=running"], "ec2 describe-instances")
    ids = [i.get("InstanceId") for r in payload.get("Reservations", []) for i in r.get("Instances", []) if i.get("InstanceId")]
    if len(ids) != 1:
        raise AccessError("expected exactly one running bastion tagged Name=" + name_tag + ", found " + str(len(ids))
                          + "; is the bastion root applied?")
    return ids[0]


def find_eks(runner: Runner, env: Dict[str, str], profile: str, cluster: str):
    c = _aws(runner, env, profile, ["eks", "describe-cluster", "--name", cluster], "eks describe-cluster").get("cluster", {})
    endpoint = (c.get("endpoint") or "").replace("https://", "").rstrip("/")
    if not endpoint:
        raise AccessError("EKS cluster " + cluster + " has no endpoint; is eks applied?")
    return endpoint, (c.get("certificateAuthority") or {}).get("data", "")


class RdsInfo(NamedTuple):
    host: str
    port: int
    master_secret_arn: str   # treated as sensitive: never logged


def find_rds(runner: Runner, env: Dict[str, str], profile: str, identifier: str) -> RdsInfo:
    dbs = _aws(runner, env, profile, ["rds", "describe-db-instances", "--db-instance-identifier", identifier],
               "rds describe-db-instances").get("DBInstances", [])
    if len(dbs) != 1:
        raise AccessError("RDS instance " + identifier + " not found; is postgresql applied?")
    ep = dbs[0].get("Endpoint") or {}
    secret = (dbs[0].get("MasterUserSecret") or {}).get("SecretArn", "")
    if not ep.get("Address"):
        raise AccessError("RDS instance " + identifier + " has no endpoint yet")
    return RdsInfo(ep["Address"], int(ep.get("Port") or 5432), secret)


# ---------------------------------------------------------------- tunnel

def tunnel_argv(profile: str, instance_id: str, host: str, remote_port: int, local_port: int) -> List[str]:
    return ["aws", "--profile", profile, "--region", REGION, "ssm", "start-session", "--target", instance_id,
            "--document-name", TUNNEL_DOCUMENT,
            "--parameters", "host=" + host + ",portNumber=" + str(remote_port) + ",localPortNumber=" + str(local_port)]


def _terminate(proc, name: str) -> None:
    """Stop the SSM session and its session-manager-plugin child (own process group)."""
    try:
        if proc.poll() is not None:
            return
        try:
            os.killpg(proc.pid, signal.SIGTERM)
        except (OSError, AttributeError):
            proc.terminate()
        try:
            proc.wait(timeout=5)
        except Exception:
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except (OSError, AttributeError):
                proc.kill()
            proc.wait(timeout=5)
    except Exception:
        _log(logging.WARNING, "tunnel_close", "tunnel process did not stop cleanly", tunnel=name, error_code="tunnel_close_failed")


@contextlib.contextmanager
def ssm_tunnel(profile: str, env: Dict[str, str], instance_id: str, host: str, remote_port: int, name: str,
               *, popen=subprocess.Popen, port_factory: Callable[[], int] = pick_free_port,
               probe: Callable[[int], bool] = port_answers, sleep: Callable[[float], None] = time.sleep,
               clock: Callable[[], float] = time.monotonic, timeout: float = READY_TIMEOUT_S,
               attempts: int = TUNNEL_ATTEMPTS) -> Iterator[int]:
    """Yield the free local port of a ready tunnel; the SSM session is always closed on exit."""
    last = "tunnel did not start"
    for attempt in range(1, attempts + 1):
        port = port_factory()
        argv = tunnel_argv(profile, instance_id, host, remote_port, port)
        _log(logging.INFO, "tunnel_open", "opening SSM port forward", tunnel=name, local_port=port, attempt=attempt)
        try:
            proc = popen(argv, env=dict(env), stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                         stderr=subprocess.DEVNULL, start_new_session=True)
        except OSError:
            raise AccessError("cannot start the aws CLI / session-manager-plugin for tunnel " + name)
        try:
            deadline = clock() + timeout
            ready = False
            while clock() < deadline:
                if proc.poll() is not None:
                    last = "SSM session for " + name + " exited before the tunnel was ready (status " + str(proc.returncode) + ")"
                    _log(logging.WARNING, "tunnel_open", last, tunnel=name, error_code="tunnel_exited", attempt=attempt)
                    break
                if probe(port):
                    ready = True
                    break
                sleep(1.0)
            else:
                last = "local port for " + name + " did not answer within " + str(int(timeout)) + "s"
                _log(logging.WARNING, "tunnel_open", last, tunnel=name, error_code="tunnel_timeout", attempt=attempt)
            if not ready:
                _terminate(proc, name)
                continue
            _log(logging.INFO, "tunnel_ready", "tunnel ready", tunnel=name, local_port=port)
            try:
                yield port
            finally:
                _terminate(proc, name)
                _log(logging.INFO, "tunnel_close", "tunnel closed", tunnel=name, local_port=port)
            return
        except BaseException:
            _terminate(proc, name)  # idempotent; covers exceptions raised while waiting
            raise
    raise AccessError(last)


@contextlib.contextmanager
def terminate_on_signals() -> Iterator[None]:
    """Turn SIGINT/SIGTERM into KeyboardInterrupt so every `finally` (tunnel close) runs."""
    def handler(signum, frame):  # noqa: ARG001
        raise KeyboardInterrupt()
    old = {}
    try:
        for sig in (signal.SIGINT, signal.SIGTERM):
            try:
                old[sig] = signal.signal(sig, handler)
            except ValueError:  # not the main thread
                pass
        yield
    finally:
        for sig, h in old.items():
            signal.signal(sig, h)


# ---------------------------------------------------------------- kubeconfig

def kubeconfig_path(repo_root: str, environment: str) -> str:
    return os.path.join(repo_root, ".sumak", "kube", environment, "config")


def kubeconfig_text(profile: str, cluster: str, tls_server_name: str, ca_data: str, local_port: int) -> str:
    """kubeconfig (JSON is valid YAML) targeting the tunnel; no token is stored (exec plugin)."""
    cfg = {
        "apiVersion": "v1", "kind": "Config", "current-context": cluster,
        "clusters": [{"name": cluster, "cluster": {
            "server": "https://127.0.0.1:" + str(local_port), "tls-server-name": tls_server_name,
            **({"certificate-authority-data": ca_data} if ca_data else {})}}],
        "users": [{"name": cluster, "user": {"exec": {
            "apiVersion": "client.authentication.k8s.io/v1beta1", "command": "aws", "interactiveMode": "Never",
            "args": ["--profile", profile, "--region", REGION, "eks", "get-token", "--cluster-name", cluster,
                     "--output", "json"]}}}],
        "contexts": [{"name": cluster, "context": {"cluster": cluster, "user": cluster}}],
    }
    return json.dumps(cfg, indent=2) + "\n"


@contextlib.contextmanager
def eks_access(environment, repo_root: str, env: Dict[str, str], runner: Runner = default_runner,
               **tunnel_kwargs) -> Iterator[Dict[str, str]]:
    """Open the EKS tunnel and write the kubeconfig under .sumak; yield {endpoint, kubeconfig, port}."""
    profile = environment.aws_profile
    instance = find_bastion(runner, env, profile, environment.bastion_name_tag)
    host, ca = find_eks(runner, env, profile, environment.cluster_name)
    path = kubeconfig_path(repo_root, environment.name)
    with ssm_tunnel(profile, env, instance, host, 443, "eks", **tunnel_kwargs) as port:
        os.makedirs(os.path.dirname(path), mode=0o700, exist_ok=True)
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as fh:
            fh.write(kubeconfig_text(profile, environment.cluster_name, host, ca, port))
        _log(logging.INFO, "kubeconfig", "kubeconfig written under .sumak", environment=environment.name, local_port=port)
        try:
            yield {"endpoint": "127.0.0.1:" + str(port), "kubeconfig": path, "port": str(port)}
        finally:
            try:
                os.remove(path)  # the port is dynamic: a stale kubeconfig would point nowhere
            except OSError:
                pass


def rds_identifier(environment) -> str:
    return "rds-core-" + environment.name


@contextlib.contextmanager
def rds_access(environment, env: Dict[str, str], runner: Runner = default_runner, **tunnel_kwargs) -> Iterator[Dict[str, object]]:
    """Open the RDS tunnel; yield {port, info} (info.master_secret_arn is sensitive: never log or print)."""
    profile = environment.aws_profile
    instance = find_bastion(runner, env, profile, environment.bastion_name_tag)
    info = find_rds(runner, env, profile, rds_identifier(environment))
    with ssm_tunnel(profile, env, instance, info.host, info.port, "rds", **tunnel_kwargs) as port:
        yield {"port": port, "info": info}


def run_access(environment, target: str, repo_root: str, env: Dict[str, str], runner: Runner = default_runner,
               emit: Callable[[str], None] = print, wait: Optional[Callable[[], None]] = None, **tunnel_kwargs) -> int:
    """`sumak access <env> eks|rds`: keep the tunnel open until Ctrl+C; print only the local endpoint."""
    setup_logging()
    if target not in ("eks", "rds"):
        raise AccessError("unknown access target: " + target + " (eks|rds)")
    _log(logging.INFO, "access", "start", environment=environment.name, target=target)
    wait = wait or (lambda: signal.pause())
    try:
        with terminate_on_signals():
            cm = (eks_access(environment, repo_root, env, runner, **tunnel_kwargs) if target == "eks"
                  else rds_access(environment, env, runner, **tunnel_kwargs))
            with cm as info:
                if target == "eks":
                    emit("EKS API tunnel: " + info["endpoint"] + "  kubeconfig: " + info["kubeconfig"])
                else:
                    emit("RDS tunnel: 127.0.0.1:" + str(info["port"]) + "  (sslmode=require; credentials are not printed)")
                emit("Press Ctrl+C to close the tunnel.")
                wait()
    except KeyboardInterrupt:
        _log(logging.INFO, "access", "interrupted; tunnel closed", environment=environment.name, target=target)
    return 0
