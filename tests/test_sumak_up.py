"""Unit tests for scripts/sumak/up.py (SCRUM-292). Every phase and every aws/kubectl/psql call is mocked."""
from __future__ import annotations

import http.server
import io
import json
import os
import ssl
import subprocess
import sys
import tempfile
import threading
import unittest
import uuid
from contextlib import redirect_stderr
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
sys.path.insert(0, str(REPO_ROOT / "tests"))
import access  # noqa: E402
import cli  # noqa: E402
import environments  # noqa: E402
import up  # noqa: E402
from test_sumak_access import FakePopen  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
PROD = environments.ENVIRONMENTS["prod"]
TUNNEL = dict(popen=FakePopen(), port_factory=lambda: 45000, probe=lambda p: True, sleep=lambda s: None)


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.calls = []
        self.out, self.err = [], []

    def tearDown(self):
        self.tmp.cleanup()

    def phases(self, fail=None, exc=None):
        def make(name):
            def run():
                self.calls.append(name)
                if name == fail:
                    raise exc or RuntimeError("boom")
                return 0
            return run
        return {p: make(p) for p in up.PHASES}

    def go(self, env="qa", phases=None, **kw):
        return up.run_up(env, phases or self.phases(), self.root, emit=self.out.append, err=self.err.append,
                         commit="abc123", **kw)

    def state(self, env="qa"):
        return json.load(open(up.state_path(self.root, env)))


class OrchestratorTest(Base):
    def test_order_and_state_written(self):
        self.assertEqual(self.go(), 0)
        self.assertEqual(self.calls, list(up.PHASES))
        st = self.state()
        self.assertEqual(sorted(st["phases"]), sorted(up.PHASES))
        self.assertEqual(st["phases"]["infra"]["commit"], "abc123")
        self.assertIn("completed_at", st["phases"]["check"])

    def test_rerun_skips_completed(self):
        self.go()
        self.calls.clear()
        self.assertEqual(self.go(), 0)
        self.assertEqual(self.calls, [])

    def test_from_redoes_that_phase_and_later(self):
        self.go()
        self.calls.clear()
        self.go(from_phase="deploy")
        self.assertEqual(self.calls, ["deploy", "admin", "smoke", "verify", "notify"])

    def test_only_runs_one_phase(self):
        self.go(only="smoke")
        self.assertEqual(self.calls, ["smoke"])
        self.assertEqual(list(self.state()["phases"]), ["smoke"])

    def test_unknown_phase_and_conflict(self):
        with self.assertRaises(up.UpError):
            self.go(only="nope")
        with self.assertRaises(up.UpError):
            self.go(from_phase="check", only="infra")

    def test_dev_and_unknown_env_rejected(self):
        with self.assertRaises(up.UpError):
            self.go(env="dev")

    def test_dry_run_executes_and_writes_nothing(self):
        self.assertEqual(self.go(dry_run=True), 0)
        self.assertEqual(self.calls, [])
        self.assertFalse(os.path.exists(up.state_path(self.root, "qa")))
        self.assertEqual(len([l for l in self.out if l.startswith("PLAN")]), len(up.PHASES))

    def test_dry_run_only_notify_on_fresh_state(self):
        self.assertEqual(self.go(only="notify", dry_run=True), 0)
        self.assertEqual(self.calls, [])
        self.assertEqual(
            self.out,
            [
                "PLAN up qa: check -> SKIP (not selected)",
                "PLAN up qa: infra -> SKIP (not selected)",
                "PLAN up qa: images -> SKIP (not selected)",
                "PLAN up qa: database -> SKIP (not selected)",
                "PLAN up qa: deploy -> SKIP (not selected)",
                "PLAN up qa: admin -> SKIP (not selected)",
                "PLAN up qa: smoke -> SKIP (not selected)",
                "PLAN up qa: verify -> SKIP (not selected)",
                "PLAN up qa: notify -> RUN",
            ],
        )
        self.assertFalse(os.path.exists(up.state_path(self.root, "qa")))

    def test_dry_run_from_deploy_on_fresh_state(self):
        self.assertEqual(self.go(from_phase="deploy", dry_run=True), 0)
        self.assertEqual(self.calls, [])
        self.assertEqual(
            self.out,
            [
                "PLAN up qa: check -> SKIP (not selected)",
                "PLAN up qa: infra -> SKIP (not selected)",
                "PLAN up qa: images -> SKIP (not selected)",
                "PLAN up qa: database -> SKIP (not selected)",
                "PLAN up qa: deploy -> RUN",
                "PLAN up qa: admin -> RUN",
                "PLAN up qa: smoke -> RUN",
                "PLAN up qa: verify -> RUN",
                "PLAN up qa: notify -> RUN",
            ],
        )
        self.assertFalse(os.path.exists(up.state_path(self.root, "qa")))

    def test_failure_stops_records_nothing_and_prints_resume(self):
        self.assertEqual(self.go(phases=self.phases(fail="images")), 1)
        self.assertEqual(self.calls, ["check", "infra", "images"])
        self.assertEqual(sorted(self.state()["phases"]), ["check", "infra"])
        text = "\n".join(self.err)
        self.assertIn("'images'", text)
        self.assertIn("./sumak up qa", text)

    def test_resume_after_failure_continues_at_failed_phase(self):
        self.go(phases=self.phases(fail="database"))
        self.calls.clear()
        self.assertEqual(self.go(), 0)
        self.assertEqual(self.calls, ["database", "deploy", "admin", "smoke", "verify", "notify"])

    def test_nonzero_return_is_failure(self):
        ph = self.phases()
        ph["check"] = lambda: 3
        self.assertEqual(self.go(phases=ph), 1)
        self.assertEqual(self.state()["phases"] if os.path.exists(up.state_path(self.root, "qa")) else {}, {})

    def test_expired_credentials_message_keeps_state(self):
        ph = self.phases(fail="deploy", exc=RuntimeError("An error occurred (ExpiredToken) when calling STS"))
        self.assertEqual(self.go(phases=ph), 1)
        text = "\n".join(self.err)
        self.assertIn("Refresh credentials.env then rerun: ./sumak up qa", text)
        self.assertEqual(sorted(self.state()["phases"]), ["check", "database", "images", "infra"])

    def test_notify_hook_replaceable(self):
        seen = []
        up.register_notify_hook(lambda env, summary: seen.append((env, dict(summary))))
        try:
            self.assertEqual(up.notify_phase("qa", {"k": "v"}), 0)
        finally:
            up.register_notify_hook(None)
        self.assertEqual(seen, [("qa", {"k": "v"})])

    def test_default_notify_succeeds(self):
        up.register_notify_hook(None)
        self.assertEqual(up.notify_phase("qa"), 0)


class CliInfraConfirmTest(unittest.TestCase):
    def test_no_tty_without_yes_refuses(self):
        with self.assertRaises(cli.CheckError):
            cli._confirm_infra("qa", "1", False, lambda: False, ask=lambda p: self.fail("must not prompt"))

    def test_yes_skips_prompt(self):
        self.assertTrue(cli._confirm_infra("qa", "1", True, lambda: False, ask=lambda p: self.fail("no prompt")))

    def test_tty_prompt_requires_environment_name(self):
        self.assertTrue(cli._confirm_infra("qa", "1", False, lambda: True, ask=lambda p: "qa"))
        self.assertFalse(cli._confirm_infra("qa", "1", False, lambda: True, ask=lambda p: "yes"))

    def test_no_apply_without_confirmation(self):
        calls = []
        orig = cli._run_terraform
        cli._run_terraform = lambda command, *a, **k: calls.append(command) or 0
        creds = Path(tempfile.mkdtemp()) / "credentials.env"
        creds.write_text("SUMAK_QA_AWS_ACCOUNT_ID=111122223333\nSUMAK_QA_AWS_ACCESS_KEY_ID=AKIAXXXX\n"
                         "SUMAK_QA_AWS_SECRET_ACCESS_KEY=s3cret\nSUMAK_QA_AWS_SESSION_TOKEN=tok\n")
        try:
            ns = type("O", (), dict(yes=False, from_phase=None, only="infra", dry_run=False, rotate_admin=False))()
            with redirect_stderr(io.StringIO()):
                rc = cli._run_up("qa", str(creds), ns, confirm=lambda *a: False)
        finally:
            cli._run_terraform = orig
        self.assertEqual(rc, 1)
        self.assertEqual(calls, [])  # nothing runs before the confirmation


class FakeRunner:
    def __init__(self, secret_exists=False, stored_password="stored-PW-xyz"):
        self.calls = []
        self.secret_exists, self.stored = secret_exists, stored_password

    def __call__(self, argv, env, stdin=None):
        self.calls.append((list(argv), dict(env), stdin))
        a = " ".join(argv)
        if "get-secret-value" in a and "admin-bootstrap" in a:
            if self.secret_exists:
                return access.Result(0, json.dumps({"username": "sumak-admin", "password": self.stored}), "")
            return access.Result(254, "", "An error occurred (ResourceNotFoundException)")
        if "get-secret-value" in a:  # RDS master
            return access.Result(0, json.dumps({"username": "master", "password": "MASTER-PW"}), "")
        if "describe-instances" in a:
            return access.Result(0, json.dumps({"Reservations": [{"Instances": [{"InstanceId": "i-0abc"}]}]}), "")
        if "describe-cluster" in a:
            return access.Result(0, json.dumps({"cluster": {"endpoint": "https://ABC.eks.amazonaws.com",
                                                            "certificateAuthority": {"data": "Q0E="}}}), "")
        if "describe-db-instances" in a:
            return access.Result(0, json.dumps({"DBInstances": [{"Endpoint": {"Address": "db.local", "Port": 5432},
                                                                 "MasterUserSecret": {"SecretArn": "arn:master"}}]}), "")
        if argv[0] == "kubectl":
            return access.Result(0, "ADMIN_CREATED\n", "")
        return access.Result(0, "", "")


class QaRecoveryRunner(FakeRunner):
    """Fake the QA recovery protocol without contacting AWS or a cluster."""

    def __init__(self, lookup='[{"id":"11111111-2222-4333-8444-555555555555"}]',
                 marker="ADMIN_CREATED"):
        super().__init__()
        self.lookup = lookup
        self.marker = marker

    def __call__(self, argv, env, stdin=None):
        if argv[0] == "kubectl":
            self.calls.append((list(argv), dict(env), stdin))
            return access.Result(0, self.marker + "\n" + self.lookup + "\n", "")
        return super().__call__(argv, env, stdin)

class QaRecoveryFailureRunner(QaRecoveryRunner):
    def __call__(self, argv, env, stdin=None):
        if argv[0] == "kubectl" and "exec" in argv:
            self.calls.append((list(argv), dict(env), stdin))
            return access.Result(1, "", "SYNTHETIC_KUBECTL_STDERR_SENTINEL")
        return super().__call__(argv, env, stdin)


class AdminTest(Base):
    def run_admin(self, env=QA, runner=None, rotate=False, extra_env=None):
        runner = runner or FakeRunner()
        try:
            child_env = {"AWS_CONFIG_FILE": "/x"}
            child_env.update(extra_env or {})
            rc = up.run_admin(env, child_env, self.root, rotate=rotate, runner=runner,
                              emit=self.out.append, **TUNNEL)
        except Exception as exc:  # surface helper-shape mismatches clearly
            self.fail("run_admin raised " + repr(exc))
        return rc, runner

    def test_creates_secret_user_and_rows_for_qa_and_prod(self):
        for env in (QA, PROD):
            rc, r = self.run_admin(env)
            self.assertEqual(rc, 0)
            joined = [" ".join(c[0]) for c in r.calls]
            self.assertTrue(any("create-secret" in j for j in joined))
            self.assertTrue(any(c[0][0] == "kubectl" and "sumak-" + env.name in c[0] for c in r.calls))
            psql = [c for c in r.calls if c[0][0] == "psql"][0]
            self.assertIn("sumak_identity", psql[0])
            self.assertIn("realms/sumak-" + env.name, psql[2])
            self.assertIn("SUPER_ADMINISTRATOR", psql[2])

    def test_password_only_on_stdin_never_argv_output_or_state(self):
        rc, r = self.run_admin()
        pw = json.loads([c for c in r.calls if "create-secret" in " ".join(c[0])][0][2]).get("SecretString")
        password = json.loads(pw)["password"]
        for argv, env, stdin in r.calls:
            self.assertNotIn(password, " ".join(argv))
            self.assertFalse(any(password in v for v in env.values()))
        kc = [c for c in r.calls if c[0][0] == "kubectl"][0]
        self.assertIn(password, kc[2])
        self.assertNotIn(password, "\n".join(self.out))
        psql = [c for c in r.calls if c[0][0] == "psql"][0]
        self.assertNotIn(password, psql[2])
        self.assertEqual(psql[1].get("PGPASSWORD"), "MASTER-PW")
        for root, _d, files in os.walk(self.root):
            for f in files:
                self.assertNotIn(password, open(os.path.join(root, f), errors="ignore").read())
        self.assertIn("sumak/qa/admin-bootstrap", "\n".join(self.out))

    def test_existing_secret_is_kept(self):
        rc, r = self.run_admin(runner=FakeRunner(secret_exists=True))
        joined = " ".join(" ".join(c[0]) for c in r.calls)
        self.assertNotIn("create-secret", joined)
        self.assertNotIn("put-secret-value", joined)
        kc = [c for c in r.calls if c[0][0] == "kubectl"][0]
        self.assertIn("stored-PW-xyz", kc[2])

    def test_rotate_writes_new_version_and_recreates_user(self):
        rc, r = self.run_admin(runner=FakeRunner(secret_exists=True), rotate=True)
        joined = " ".join(" ".join(c[0]) for c in r.calls)
        self.assertIn("put-secret-value", joined)
        kc = [c for c in r.calls if c[0][0] == "kubectl"][0]
        self.assertNotIn("stored-PW-xyz", kc[2])
        self.assertIn('if [ "1" = "1" ]', kc[0][-1])

    def test_ids_are_deterministic_per_env(self):
        expected = uuid.uuid5(uuid.NAMESPACE_DNS, up.ADMIN_USERNAME + ".qa.sumak")
        self.assertEqual(up.admin_ids("qa")["user"], str(expected))
        self.assertNotEqual(up.admin_ids("qa")["user"], up.admin_ids("prod")["user"])

    def test_qa_web_origin_uses_created_marker_and_exact_lookup_uuid_for_bootstrap_sql(self):
        actual_id = "11111111-2222-4333-8444-555555555555"
        runner = QaRecoveryRunner(marker="ADMIN_CREATED",
                                  lookup=json.dumps([{"id": actual_id}]))

        rc, runner = self.run_admin(
            runner=runner, extra_env={"SUMAK_QA_WEB_ORIGIN": "https://qa.sumak.example"})

        self.assertEqual(rc, 0)
        kubectl = [call for call in runner.calls if call[0][0] == "kubectl"]
        self.assertEqual(len(kubectl), 1)
        self.assertIn("username=sumak-admin", " ".join(kubectl[0][0]))
        psql = [call for call in runner.calls if call[0][0] == "psql"][0]
        sql = psql[2]
        self.assertIn(actual_id, sql)
        self.assertNotIn(up.admin_ids("qa")["user"], sql)
        self.assertIn("https://qa.sumak.example/realms/sumak-qa", sql)
        self.assertIn("ON CONFLICT (id) DO UPDATE", sql)
        account_upsert = sql.split("INSERT INTO role_assignment", 1)[0]
        self.assertIn("WHERE identity_account.channel='STAFF'", account_upsert)

    def test_user_json_requires_password_change_only_when_asked(self):
        plain = json.loads(up.keycloak_user_json("dev", "pw"))
        self.assertNotIn("requiredActions", plain)
        forced = json.loads(up.keycloak_user_json("dev", "pw", require_change=True))
        self.assertEqual(forced["requiredActions"], ["UPDATE_PASSWORD"])

    def test_non_qa_admin_is_created_with_forced_password_change(self):
        rc, runner = self.run_admin()
        self.assertEqual(rc, 0)
        kc = [c for c in runner.calls if c[0][0] == "kubectl"][0]
        self.assertIn("UPDATE_PASSWORD", kc[2])

    def test_qa_admin_forces_change_only_after_control_check_and_only_when_created(self):
        rc, runner = self.run_admin(
            runner=QaRecoveryRunner(), extra_env={"SUMAK_QA_WEB_ORIGIN": "https://qa.sumak.example"})
        self.assertEqual(rc, 0)
        kc = [c for c in runner.calls if c[0][0] == "kubectl"][0]
        script, stdin = kc[0][-1], kc[2]
        # the password grant used to verify control fails on accounts with a required action,
        # so the creation payload must not carry it and the script applies it afterwards
        self.assertNotIn("UPDATE_PASSWORD", stdin)
        self.assertIn("UPDATE_PASSWORD", script)
        self.assertLess(script.index("/protocol/openid-connect/token"), script.index("UPDATE_PASSWORD"))
        self.assertIn('created=1', script)
        self.assertIn('if [ "$created" = "1" ]', script)

    def test_qa_recovery_accepts_existing_marker_with_single_actual_user(self):
        runner = QaRecoveryRunner(marker="ADMIN_EXISTS")

        rc, runner = self.run_admin(
            runner=runner, extra_env={"SUMAK_QA_WEB_ORIGIN": "https://qa.sumak.example"})

        self.assertEqual(rc, 0)
        self.assertTrue(any(call[0][0] == "psql" for call in runner.calls))

    def test_qa_recovery_rejects_invalid_missing_or_ambiguous_lookup_before_sql(self):
        invalid_results = ("not-json", "{}", "[]",
                           '[{"id":"not-a-uuid"}]',
                           '[{"id":"11111111-2222-4333-8444-555555555555"},'
                           '{"id":"aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"}]')
        for result in invalid_results:
            with self.subTest(result=result):
                runner = QaRecoveryRunner(lookup=result)
                with self.assertRaises(up.UpError):
                    up.run_admin(
                        QA, {"AWS_CONFIG_FILE": "/x",
                             "SUMAK_QA_WEB_ORIGIN": "https://qa.sumak.example"},
                        self.root, runner=runner, emit=self.out.append, **TUNNEL)
                self.assertFalse(any(call[0][0] == "psql" for call in runner.calls))

    def test_qa_admin_verification_failure_hides_stderr_and_stops_before_sql(self):
        sentinel = "SYNTHETIC_KUBECTL_STDERR_SENTINEL"
        runner = QaRecoveryFailureRunner()

        with self.assertRaises(up.UpError) as failure:
            up.run_admin(
                QA,
                {"AWS_CONFIG_FILE": "/x", "SUMAK_QA_WEB_ORIGIN": "https://qa.sumak.example"},
                self.root,
                runner=runner,
                emit=self.out.append,
                **TUNNEL,
            )

        self.assertNotIn(sentinel, str(failure.exception))
        self.assertNotIn(sentinel, "\n".join(self.out))
        self.assertTrue(any(call[0][0] == "kubectl" and "exec" in call[0] for call in runner.calls))
        self.assertFalse(any(call[0][0] == "psql" for call in runner.calls))


class SmokeTest(Base):
    def runner(self):
        return lambda argv, env, stdin=None: access.Result(0, "sumak-qa-123.elb.amazonaws.com\n", "")

    def test_success_prints_url_and_secret(self):
        rc = up.run_smoke(QA, {}, runner=self.runner(), fetch=lambda u: 200, sleep=lambda s: None, emit=self.out.append)
        self.assertEqual(rc, 0)
        text = "\n".join(self.out)
        self.assertIn("https://sumak-qa-123.elb.amazonaws.com/", text)
        self.assertIn("sumak/qa/admin-bootstrap", text)

    def test_retries_then_succeeds(self):
        codes = iter([0, 503, 200])
        sleeps = []
        rc = up.run_smoke(QA, {}, runner=self.runner(), fetch=lambda u: next(codes), sleep=sleeps.append, emit=self.out.append)
        self.assertEqual(rc, 0)
        self.assertEqual(len(sleeps), 2)

    def test_fails_nonzero_after_timeout(self):
        now = [0.0]

        def sleep(s):
            now[0] += s
        with self.assertRaises(up.UpError) as ctx:
            up.run_smoke(QA, {}, runner=self.runner(), fetch=lambda u: 503, sleep=sleep, clock=lambda: now[0], timeout=60)
        self.assertIn("smoke failed", str(ctx.exception))

    def test_failure_through_orchestrator_is_exit_1(self):
        ph = {p: (lambda: 0) for p in up.PHASES}

        def bad():
            raise up.UpError("smoke failed: x")
        ph["smoke"] = bad
        self.assertEqual(self.go(phases=ph), 1)


def _self_signed(directory, name):
    """A certificate shaped like the Terraform one: self-signed, DNS name only, server authentication."""
    key, cert = os.path.join(directory, name + ".key"), os.path.join(directory, name + ".crt")
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1", "-subj", "/CN=" + name,
                    "-addext", "subjectAltName=DNS:" + name, "-addext", "extendedKeyUsage=serverAuth",
                    "-keyout", key, "-out", cert], check=True, capture_output=True)
    return cert, key


class _Ok(http.server.BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802 - name fixed by http.server
        self.send_response(200)
        self.end_headers()

    def log_message(self, *args):
        pass


class PinnedCertificateTests(unittest.TestCase):
    NAME = "sumak-qa.sumak.test"

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cert, key = _self_signed(cls.tmp.name, cls.NAME)
        other, _ = _self_signed(cls.tmp.name, "other.sumak.test")
        cls.pem, cls.other_pem = Path(cert).read_text(), Path(other).read_text()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        cls.server = http.server.HTTPServer(("127.0.0.1", 0), _Ok)
        cls.server.socket = context.wrap_socket(cls.server.socket, server_side=True)
        cls.server.handle_error = lambda request, address: None
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.url = "https://127.0.0.1:%d/health" % cls.server.server_address[1]

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.tmp.cleanup()

    def test_listener_certificate_is_trusted(self):
        self.assertEqual(up.pinned_fetch(self.pem, self.NAME)(self.url), 200)

    def test_any_other_certificate_is_refused(self):
        self.assertEqual(up.pinned_fetch(self.other_pem, self.NAME)(self.url), 0)

    def test_wrong_name_is_refused(self):
        self.assertEqual(up.pinned_fetch(self.pem, "other.sumak.test")(self.url), 0)

    def test_certificate_is_read_from_the_https_listener(self):
        calls = []
        replies = {"describe-load-balancers": "arn:lb", "describe-listeners": "arn:cert",
                   "get-certificate": {"Certificate": "LEAF", "CertificateChain": "CHAIN"},
                   "describe-certificate": "*.example.test"}

        def runner(argv, env, stdin=None):
            calls.append(argv)
            return access.Result(0, json.dumps(replies[argv[6]]), "")

        self.assertEqual(up.listener_certificate(runner, {}, QA), ("LEAF\nCHAIN", "smoke.example.test"))
        self.assertEqual([c[6] for c in calls], list(replies))
        self.assertIn("arn:cert", calls[2])

    def test_unreadable_certificate_stops_the_smoke(self):
        with self.assertRaisesRegex(up.UpError, "describe load balancer"):
            up.listener_certificate(lambda *a: access.Result(255, "", "denied"), {}, QA)


if __name__ == "__main__":
    unittest.main()
