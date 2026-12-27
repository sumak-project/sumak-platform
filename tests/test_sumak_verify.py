"""Unit tests for scripts/sumak/verify.py (SCRUM-354). Ports and adapters: the pure core runs against a fake ClusterProbe;
the kubectl adapter is tested with a fake runner. Nothing touches AWS or a cluster."""
from __future__ import annotations

import io
import json
import logging
import sys
import unittest
from pathlib import Path
from unittest import mock

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
import access  # noqa: E402
import deploy  # noqa: E402
import environments  # noqa: E402
import up  # noqa: E402
import verify  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
NON_SPRING = ("keycloak", "kafka", "rabbitmq")


class FakeProbe:
    """Scripted ClusterProbe: per-component list of (ready, desired) answers (last one repeats) and http statuses."""

    def __init__(self, ready=None, http=None):
        self.ready, self.http = dict(ready or {}), dict(http or {})
        self.deploy_calls, self.http_calls = [], []

    @staticmethod
    def _next(table, key, default):
        seq = table.get(key, default)
        if isinstance(seq, list):
            return seq.pop(0) if len(seq) > 1 else seq[0]
        return seq

    def deployment_ready(self, namespace, name):
        self.deploy_calls.append((namespace, name))
        return self._next(self.ready, name, (1, 1))

    def http_status(self, namespace, service, port, path):
        self.http_calls.append((namespace, service, port, path))
        return self._next(self.http, service, 200)


def run(probe, **kw):
    out, now = [], [0.0]
    kw.setdefault("sleep", lambda s: now.__setitem__(0, now[0] + s))
    kw.setdefault("clock", lambda: now[0])
    kw.setdefault("timeout", 60.0)
    rc = verify.run_verify(QA, probe, emit=out.append, **kw)
    return rc, out


class PlanTests(unittest.TestCase):
    def test_plan_derives_from_deploy_constants_and_skips_headless(self):
        names = [c.component for c in verify.plan_checks(QA)]
        expected = [c for c in deploy.PLATFORM + deploy.SERVICES + deploy.EDGE if c != "grpc-headless"]
        self.assertEqual(names, expected)
        self.assertNotIn("grpc-headless", names)
        self.assertNotIn("works-svc", names)

    def test_adding_a_service_adds_a_check(self):
        with mock.patch.object(deploy, "SERVICES", deploy.SERVICES + ("new-svc",)):
            self.assertIn("new-svc", [c.component for c in verify.plan_checks(QA)])

    def test_namespace_and_http_target(self):
        checks = {c.component: c for c in verify.plan_checks(QA)}
        self.assertEqual(checks["identity-svc"].namespace, "sumak-qa")
        self.assertEqual((checks["identity-svc"].port, checks["identity-svc"].path), (8080, "/health/ready"))
        self.assertEqual((checks["api-gateway"].port, checks["api-gateway"].path), (8080, "/health/ready"))
        for name in NON_SPRING:
            self.assertIsNone(checks[name].path)


class RunVerifyTests(unittest.TestCase):
    def test_all_ready_is_pass(self):
        rc, out = run(FakeProbe())
        self.assertEqual(rc, 0)
        self.assertTrue(any(l.startswith("PASS identity-svc") for l in out))
        self.assertFalse(any(l.startswith("FAIL") for l in out))

    def test_pod_starting_then_ready_after_retry(self):
        probe = FakeProbe(ready={"identity-svc": [(0, 1), (0, 1), (1, 1)]})
        rc, out = run(probe)
        self.assertEqual(rc, 0)
        self.assertEqual(sum(1 for c in probe.deploy_calls if c[1] == "identity-svc"), 3)

    def test_never_ready_raises_naming_component(self):
        probe = FakeProbe(ready={"config-svc": (0, 1)})
        out = []
        with self.assertRaises(up.UpError) as ctx:
            verify.run_verify(QA, probe, sleep=lambda s: None, clock=iter(range(0, 10000, 20)).__next__, timeout=60,
                              emit=out.append)
        self.assertIn("config-svc", str(ctx.exception))
        self.assertTrue(any(l.startswith("FAIL config-svc") and "0/1" in l for l in out))

    def test_http_503_is_fail(self):
        probe = FakeProbe(http={"geo-svc": 503})
        with self.assertRaises(up.UpError) as ctx:
            run(probe)
        self.assertIn("geo-svc", str(ctx.exception))

    def test_non_spring_components_only_check_readiness(self):
        probe = FakeProbe()
        run(probe)
        probed = {c[1] for c in probe.http_calls}
        for name in NON_SPRING:
            self.assertNotIn(name, probed)
            self.assertIn(("sumak-qa", name), probe.deploy_calls)

    def test_authenticated_check_is_not_run_and_exit_stays_zero(self):
        rc, out = run(FakeProbe())
        self.assertEqual(rc, 0)
        line = [l for l in out if l.startswith("NOT_RUN")]
        self.assertEqual(len(line), 1)
        self.assertIn("token source for QA not decided (admin has forced password change)", line[0])
        self.assertFalse(any(l.startswith("PASS") and "authenticated" in l for l in out))

    def test_scale_to_zero_is_not_pass(self):
        with self.assertRaises(up.UpError):
            run(FakeProbe(ready={"kafka": (0, 0)}))

    def test_logs_have_json_fields_and_no_token(self):
        access.setup_logging()
        stream = io.StringIO()
        handler = logging.StreamHandler(stream)
        access.LOG.addHandler(handler)
        self.addCleanup(access.LOG.removeHandler, handler)
        access.LOG.setLevel(logging.DEBUG)
        run(FakeProbe())
        text = stream.getvalue()
        records = [json.loads(l) for l in text.splitlines() if l.strip()]
        self.assertTrue(records)
        self.assertTrue(all(r["operation"] == "verify" and "level" in r and r["service"] == "sumak-cli" for r in records))
        self.assertTrue(any("duration_ms" in r for r in records))
        for bad in ("eyJ", "Bearer", "password"):
            self.assertNotIn(bad, text)


class KubectlProbeTests(unittest.TestCase):
    def runner(self, replies):
        calls = []

        def fn(argv, env, stdin=None):
            calls.append((argv, env))
            return replies.pop(0)
        fn.calls = calls
        return fn

    def test_deployment_ready_parses_json(self):
        body = json.dumps({"spec": {"replicas": 2}, "status": {"readyReplicas": 1}})
        r = self.runner([access.Result(0, body, "")])
        probe = verify.KubectlProbe(r, {"KUBECONFIG": "/k"})
        self.assertEqual(probe.deployment_ready("sumak-qa", "identity-svc"), (1, 2))
        argv, env = r.calls[0]
        self.assertEqual(argv[:5], ["kubectl", "-n", "sumak-qa", "get", "deploy"])
        self.assertIn("identity-svc", argv)
        self.assertEqual(env["KUBECONFIG"], "/k")

    def test_missing_ready_replicas_is_zero_and_missing_deploy_is_zero_of_zero(self):
        r = self.runner([access.Result(0, json.dumps({"spec": {"replicas": 1}, "status": {}}), ""),
                         access.Result(1, "", "NotFound")])
        probe = verify.KubectlProbe(r, {})
        self.assertEqual(probe.deployment_ready("sumak-qa", "a"), (0, 1))
        self.assertEqual(probe.deployment_ready("sumak-qa", "b"), (0, 0))

    def test_http_status_uses_api_server_proxy(self):
        r = self.runner([access.Result(0, '{"status":"UP"}', ""), access.Result(1, "", "ServiceUnavailable (503)"),
                         access.Result(1, "", "boom")])
        probe = verify.KubectlProbe(r, {})
        self.assertEqual(probe.http_status("sumak-qa", "identity-svc", 8080, "/health/ready"), 200)
        argv = r.calls[0][0]
        self.assertEqual(argv, ["kubectl", "get", "--raw",
                                "/api/v1/namespaces/sumak-qa/services/identity-svc:8080/proxy/health/ready"])
        self.assertEqual(probe.http_status("sumak-qa", "x", 8080, "/health/ready"), 503)
        self.assertEqual(probe.http_status("sumak-qa", "x", 8080, "/health/ready"), 0)


if __name__ == "__main__":
    unittest.main()
