"""Fail-closed behaviour of the load, integration and runtime-security gate runners."""

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts/ci"))
import run_identity_integration_gate as integration_gate  # noqa: E402
import run_load_stress_gate as load_gate  # noqa: E402
import run_runtime_security_gate as security_gate  # noqa: E402

SHA = "a" * 40
TARGET = "https://service.invalid/health/ready"


def run_gate(module, arguments):
    output = io.StringIO()
    with (
        patch.object(sys, "argv", ["gate", *arguments]),
        contextlib.redirect_stdout(output),
        contextlib.redirect_stderr(output),
    ):
        code = module.main()
    return code, output.getvalue()


class GateCase(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name).resolve()
        self.evidence = self.directory / "evidence.json"

    def document(self):
        return json.loads(self.evidence.read_text(encoding="utf-8"))


class LoadStressGateTests(GateCase):
    def run_load(self, *extra, k6="/opt/bin/k6", docker=None, p95=120.0, errors=0.0, exit_status=0):
        def fake_run(invocation, **_options):
            summary = self.evidence.with_suffix(".summary.json")
            summary.write_text(json.dumps({"metrics": {
                "http_req_duration": {"p(95)": p95}, "http_req_failed": {"value": errors},
            }}), encoding="utf-8")
            return subprocess.CompletedProcess(invocation, exit_status, "k6 output")

        tools = {"k6": k6, "docker": docker}
        with (
            patch("shutil.which", side_effect=tools.get),
            patch("subprocess.run", side_effect=fake_run),
        ):
            code, _ = run_gate(load_gate, [
                "--source-sha", SHA, "--evidence", str(self.evidence), *extra,
            ])
        return code, self.document()

    def test_missing_target_is_blocked_and_not_run(self):
        code, document = self.run_load()
        self.assertEqual(1, code)
        self.assertEqual(("BLOCKED_CAPACITY", "NOT_RUN"), (document["status"], document["command"]))
        self.assertIsNone(document["exit_status"])

    def test_observed_run_within_thresholds_passes(self):
        code, document = self.run_load("--target", TARGET, "--resource-observation", "cpu 5%")
        self.assertEqual((0, "PASS"), (code, document["status"]))
        self.assertEqual(["evidence.log", "evidence.summary.json"], document["evidence"])
        workload = self.evidence.with_suffix(".js").read_text(encoding="utf-8")
        self.assertIn(json.dumps(TARGET), workload)
        self.assertIn("vus: 2, duration: '10s'", workload)

    def test_slow_erroneous_or_failed_runs_fail(self):
        for options in ({"p95": 2500.0}, {"errors": 0.5}, {"exit_status": 99}, {"p95": None}):
            with self.subTest(options):
                code, document = self.run_load(
                    "--target", TARGET, "--resource-observation", "cpu 5%", **options)
                self.assertEqual((1, "FAIL"), (code, document["status"]))

    def test_run_without_resource_observation_is_blocked(self):
        _, document = self.run_load("--target", TARGET)
        self.assertEqual("BLOCKED_CAPACITY", document["status"])
        self.assertEqual("NOT_RECORDED", document["resource"]["observation"])

    def test_docker_fallback_forwards_variable_names_only(self):
        script = self.directory / "custom.js"
        script.write_text("export default function () {}\n", encoding="utf-8")
        _, document = self.run_load(
            "--target", TARGET, "--script", str(script), "--pass-env", "SYNTHETIC_TOKEN",
            k6=None, docker="/opt/bin/docker",
        )
        self.assertTrue(document["command"].startswith("docker run --rm"))
        self.assertIn("-e SYNTHETIC_TOKEN", document["command"])
        self.assertEqual(
            script.read_text(encoding="utf-8"),
            self.evidence.with_suffix(".js").read_text(encoding="utf-8"),
        )

    def test_no_k6_and_no_docker_is_not_run(self):
        code, document = self.run_load("--target", TARGET, k6=None)
        self.assertEqual((1, "NOT_RUN"), (code, document["status"]))

    def test_short_source_sha_is_rejected(self):
        with self.assertRaises(SystemExit):
            run_gate(load_gate, ["--source-sha", "abc", "--evidence", str(self.evidence)])

    def test_container_samples_are_taken_while_the_workload_runs(self):
        class Process:
            def __init__(self, _invocation, stdout, **_options):
                stdout.write("workload done")
                self.polls = [None, None, None, 0]
                self.returncode = 0

            def poll(self):
                return self.polls.pop(0) if self.polls else 0

        stats = subprocess.CompletedProcess([], 0, "db cpu=1% mem=10MiB\n")
        with (
            patch("subprocess.Popen", Process),
            patch("subprocess.run", return_value=stats),
            patch("time.sleep"),
        ):
            completed, samples = load_gate.run(["k6"], {}, ["db"])
        self.assertEqual("workload done", completed.stdout)
        self.assertEqual(["db cpu=1% mem=10MiB"], samples)

    def test_samples_become_the_resource_observation(self):
        completed = subprocess.CompletedProcess([], 0, "ok")
        with (
            patch("shutil.which", return_value="/opt/bin/k6"),
            patch.object(load_gate, "run", return_value=(completed, ["db cpu=1%", "db cpu=2%"])),
        ):
            run_gate(load_gate, [
                "--source-sha", SHA, "--evidence", str(self.evidence), "--target", TARGET,
                "--observe-container", "db",
            ])
        self.assertIn("2 samples", self.document()["resource"]["observation"])
        self.assertIn("evidence.resources.txt", self.document()["evidence"])

    def test_unavailable_docker_stats_yields_an_empty_sample(self):
        failed = subprocess.CompletedProcess([], 1, "")
        with patch("subprocess.run", return_value=failed):
            self.assertEqual("", load_gate.observe(["db"]))


THIRTEEN_SERVICES = (
    "identity-svc", "config-svc", "citizen-profile-svc", "notification-svc", "incident-svc",
    "geo-svc", "budget-svc", "works-svc", "media-svc", "registry-svc", "vote-eligibility-svc",
    "vote-ballot-svc", "vote-tally-svc", "engagement-svc",
)
WORKFLOW = Path(__file__).resolve().parents[1] / ".github/workflows/promotion-integration-gate.yml"


class IntegrationGateScopeTests(GateCase):
    def test_gate_covers_exactly_the_thirteen_services_with_one_command_each(self):
        self.assertEqual(set(THIRTEEN_SERVICES), set(integration_gate.SERVICES))
        self.assertEqual(len(THIRTEEN_SERVICES), len(integration_gate.SERVICES))
        self.assertEqual(set(THIRTEEN_SERVICES), set(integration_gate.COMMANDS))
        for service, command in integration_gate.COMMANDS.items():
            self.assertIn(f":services:{service}:integrationTest", command)
            self.assertIn(f":services:{service}:cleanIntegrationTest", command)

    def test_workflow_uploads_result_and_report_dirs_for_every_service(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        for service in integration_gate.SERVICES:
            for kind in ("test-results", "reports/tests"):
                self.assertIn(f"services/{service}/build/{kind}/integrationTest", workflow)

    def test_workflow_lists_no_service_outside_the_gate(self):
        import re
        listed = set(re.findall(r"services/([a-z-]+-svc)/build/", WORKFLOW.read_text(encoding="utf-8")))
        self.assertEqual(set(integration_gate.SERVICES), listed)

    def test_one_failing_service_among_thirteen_fails_the_gate(self):
        def gradle(command, cwd, **_options):
            service = command[1].split(":")[2]
            directory = Path(cwd) / "services" / service / "build/test-results/integrationTest"
            directory.mkdir(parents=True, exist_ok=True)
            failures = "1" if service == "registry-svc" else "0"
            (directory / "TEST-suite.xml").write_text(
                f'<testsuite tests="1" errors="0" failures="{failures}" skipped="0"/>', encoding="utf-8")
            return subprocess.CompletedProcess(command, 0, "out")

        with patch("subprocess.run", side_effect=gradle):
            code, _ = run_gate(integration_gate, [
                "--root", str(self.directory), "--source-sha", SHA, "--evidence", str(self.evidence)])
        document = self.document()
        self.assertEqual(1, code)
        self.assertEqual("FAIL", document["status"])
        self.assertEqual("FAIL", document["components"]["registry-svc"]["status"])
        self.assertEqual(13, sum(c["status"] == "PASS" for c in document["components"].values()))


class IntegrationGateTests(GateCase):
    def run_integration(self, report=None, exit_status=0):
        def gradle(command, cwd, **_options):
            service = command[1].split(":")[2]
            directory = Path(cwd) / "services" / service / "build/test-results/integrationTest"
            directory.mkdir(parents=True, exist_ok=True)
            if report:
                (directory / "TEST-suite.xml").write_text(report, encoding="utf-8")
            return subprocess.CompletedProcess(command, exit_status, "gradle output")

        stale = self.directory / "services/identity-svc/build/test-results/integrationTest"
        stale.mkdir(parents=True, exist_ok=True)
        (stale / "TEST-stale.xml").write_text(
            '<testsuite tests="1" errors="0" failures="0" skipped="0"/>', encoding="utf-8")
        with patch("subprocess.run", side_effect=gradle):
            code, output = run_gate(integration_gate, [
                "--root", str(self.directory), "--source-sha", SHA, "--evidence", str(self.evidence),
            ])
        return code, output

    def test_complete_reports_for_every_service_pass(self):
        code, _ = self.run_integration('<testsuite tests="3" errors="0" failures="0" skipped="0"/>')
        document = self.document()
        self.assertEqual((0, "PASS"), (code, document["status"]))
        self.assertEqual(set(integration_gate.COMMANDS), set(document["components"]))
        self.assertEqual(set(THIRTEEN_SERVICES), set(document["components"]))
        for name in document["evidence"]:
            self.assertEqual("gradle output", (self.directory / name).read_text(encoding="utf-8"))

    def test_stale_reports_cannot_hide_a_task_without_tests(self):
        code, output = self.run_integration()
        self.assertEqual(1, code)
        self.assertEqual("FAIL", self.document()["components"]["identity-svc"]["status"])
        self.assertIn("evidence missing", output)

    def test_skipped_malformed_or_foreign_reports_fail(self):
        for report in (
            '<testsuite tests="3" errors="0" failures="0" skipped="1"/>',
            '<testsuite tests="0" errors="0" failures="0" skipped="0"/>',
            '<other tests="1"/>',
            "<testsuite",
        ):
            with self.subTest(report):
                self.assertEqual(1, self.run_integration(report)[0])

    def test_gradle_exit_status_is_propagated(self):
        code, _ = self.run_integration(
            '<testsuite tests="1" errors="0" failures="0" skipped="0"/>', exit_status=7)
        self.assertEqual(7, code)

    def test_abbreviated_source_sha_is_blocked_before_running(self):
        with patch("subprocess.run") as run:
            code, _ = run_gate(integration_gate, ["--source-sha", "abc", "--evidence", str(self.evidence)])
        self.assertEqual(2, code)
        run.assert_not_called()


class RuntimeSecurityGateTests(GateCase):
    def run_security(self, *extra, failing=()):
        def command(arguments, **_options):
            failed = any(part in " ".join(arguments) for part in failing)
            return subprocess.CompletedProcess(arguments, 1 if failed else 0, "log line")

        with patch("subprocess.run", side_effect=command):
            code, _ = run_gate(security_gate, [
                "--root", str(self.directory), "--source-sha", SHA,
                "--evidence", str(self.evidence), *extra,
            ])
        return code, self.document()

    def test_local_tests_alone_never_pass_the_gate(self):
        code, document = self.run_security()
        self.assertEqual(1, code)
        self.assertNotEqual("PASS", document["status"])
        self.assertEqual("NOT_RUN", document["components"]["dast"]["status"])

    def test_every_runtime_command_succeeding_passes(self):
        code, document = self.run_security(
            "--live-oidc-command", "check oidc", "--deployed-abac-command", "check abac",
            "--dast-command", "check dast")
        self.assertEqual((0, "PASS"), (code, document["status"]))
        log = self.directory / f"runtime-security-{SHA}.log"
        self.assertIn("$ check dast", log.read_text(encoding="utf-8"))

    def test_a_failing_runtime_or_local_check_fails_the_gate(self):
        code, document = self.run_security(
            "--live-oidc-command", "check oidc", "--deployed-abac-command", "check abac",
            "--dast-command", "check dast", failing=("check abac", "config-svc"))
        self.assertEqual(1, code)
        self.assertEqual("FAIL", document["components"]["deployed_abac_endpoint"]["status"])
        self.assertEqual("FAIL", document["components"]["local_config_authorization"]["status"])
        self.assertEqual("PASS", document["components"]["local_identity_authorization_oidc"]["status"])


if __name__ == "__main__":
    unittest.main()
