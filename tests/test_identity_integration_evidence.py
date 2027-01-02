#!/usr/bin/env python3
"""Regression policy tests for the Identity integration evidence gate."""

from __future__ import annotations

import re
import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "services/identity-svc/build.gradle.kts"
CONFIG_BUILD = ROOT / "services/config-svc/build.gradle.kts"
WORKFLOWS = ROOT / ".github/workflows"


class IdentityIntegrationEvidenceTests(unittest.TestCase):
    def test_identity_declares_explicit_test_runtime_integration_task(self):
        build = BUILD.read_text(encoding="utf-8")
        self.assertRegex(build, r'(?s)tasks\.register<Test>\("integrationTest"\).*?')
        self.assertRegex(build, r'include\("\*\*/\*IT\.class"\)')
        self.assertRegex(build, r'testClassesDirs\s*=\s*sourceSets\["test"\]\.output\.classesDirs')
        self.assertRegex(build, r'classpath\s*=\s*sourceSets\["test"\]\.runtimeClasspath')

    def test_config_declares_explicit_test_runtime_integration_task(self):
        build = CONFIG_BUILD.read_text(encoding="utf-8")
        self.assertRegex(build, r'tasks\.register<Test>\("integrationTest"\)')
        self.assertRegex(build, r'include\("\*\*/\*IT\.class"\)')
        self.assertRegex(build, r'testClassesDirs\s*=\s*sourceSets\["test"\]\.output\.classesDirs')
        self.assertRegex(build, r'classpath\s*=\s*sourceSets\["test"\]\.runtimeClasspath')

    def test_service_integration_evidence_covers_identity_and_config(self):
        candidates = list((ROOT / "scripts").rglob("*integration*"))
        candidates += list(WORKFLOWS.glob("*integration*"))
        source = "\n".join(
            path.read_text(encoding="utf-8")
            for path in candidates
            if path.is_file() and path.suffix != ".pyc"  # bytecode of imported scripts
        )
        for service in ("identity-svc", "config-svc"):
            with self.subTest(service=service):
                self.assertIn(f'"{service}"', source)
        self.assertIn(":services:{service}:integrationTest", source)
        self.assertIn("source_sha", source)
        self.assertIn("BLOCKED_CONTRACT", source)
        self.assertIn("NOT_RUN", source)

    def test_ci_invokes_exact_identity_integration_command(self):
        workflow = (WORKFLOWS / "promotion-integration-gate.yml").read_text(encoding="utf-8")
        self.assertIn("python3 scripts/ci/run_identity_integration_gate.py", workflow)
        self.assertIn("uses: ./.github/workflows/promotion-integration-gate.yml", (WORKFLOWS / "test-suite.yml").read_text(encoding="utf-8"))

    def test_evidence_runner_and_workflow_bind_sha_and_fail_closed(self):
        candidates = list((ROOT / "scripts").rglob("*integration*"))
        candidates += list(WORKFLOWS.glob("*integration*"))
        source = "\n".join(
            path.read_text(encoding="utf-8")
            for path in candidates
            if path.is_file() and path.suffix != ".pyc"  # bytecode of imported scripts
        )
        self.assertRegex(source, r"(?i)(source_sha|commit).{0,120}40")
        self.assertIn(":services:{service}:integrationTest", source)
        self.assertIn("--no-daemon", source)
        for required in ("exit_status", "observed_result", "evidence"):
            self.assertIn(required, source)
        self.assertIn("completed.returncode == 0 and reports_pass(reports)", source)

    def test_missing_broker_is_blocked_and_cannot_pass_overall_gate(self):
        candidates = list((ROOT / "scripts").rglob("*integration*"))
        candidates += list(WORKFLOWS.glob("*integration*"))
        source = "\n".join(
            path.read_text(encoding="utf-8")
            for path in candidates
            if path.is_file() and path.suffix != ".pyc"  # bytecode of imported scripts
        )
        self.assertIn("BLOCKED_CONTRACT", source)
        self.assertIn("NOT_RUN", source)
        self.assertRegex(source, r"(?is)BLOCKED_CONTRACT.{0,200}NOT_RUN")
        self.assertRegex(source, r"(?is)(BLOCKED_CONTRACT|NOT_RUN).{0,300}(non.?zero|exit 1|FAIL)")
        for outcome in ("missing", "failed", "skipped", "cancelled", "NOT_RUN"):
            with self.subTest(outcome=outcome):
                self.assertRegex(source, rf"(?i){re.escape(outcome)}")

    def test_workflow_upload_is_always_sha_named_and_has_no_deployment_access(self):
        workflow_paths = list(WORKFLOWS.glob("*integration*"))
        source = "\n".join(path.read_text(encoding="utf-8") for path in workflow_paths)
        self.assertRegex(source, r"(?m)^\s*if:\s*always\(\)")
        self.assertRegex(source, r"(?i)name:.*\$\{\{\s*github\.sha\s*\}\}")
        forbidden = re.compile(r"(?i)\b(aws|terraform apply|kubectl|helm upgrade|prod|deploy)\b")
        self.assertIsNone(forbidden.search(source))

    def test_runtime_security_gate_covers_local_identity_and_config_security(self):
        runner = ROOT / "scripts/ci/run_runtime_security_gate.py"
        source = runner.read_text(encoding="utf-8")
        for service in ("identity-svc", "config-svc"):
            with self.subTest(service=service):
                self.assertIn(f":services:{service}:test", source)
        for status in ("NOT_RUN", "FAIL"):
            self.assertIn(status, source)

    def test_integration_gate_requires_nonempty_success_reports_for_each_service(self):
        sha = "a" * 40
        services = ("identity-svc", "config-svc", "citizen-profile-svc", "notification-svc", "incident-svc", "geo-svc", "budget-svc", "works-svc", "media-svc", "registry-svc", "vote-eligibility-svc", "vote-ballot-svc", "vote-tally-svc", "engagement-svc")
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            gradlew = root / "gradlew"
            gradlew.write_text(
                "#!/usr/bin/env python3\n"
                "import sys\n"
                "from pathlib import Path\n"
                "service = next(x.split(':')[-2] for x in sys.argv if x.startswith(':services:'))\n"
                "base = Path('services') / service / 'build/test-results/integrationTest'\n"
                "if Path('mode').read_text().strip() != 'missing':\n"
                " base.mkdir(parents=True, exist_ok=True)\n"
                " mode = Path('mode').read_text().strip()\n"
                " attrs = {'tests':'1','errors':'0','failures':'0','skipped':'0'}\n"
                " if mode == 'empty': attrs['tests']='0'\n"
                " if mode == 'skipped': attrs.update(tests='1', skipped='1')\n"
                " if mode == 'failed': attrs.update(tests='1', failures='1')\n"
                " (base / 'TEST-results.xml').write_text('<testsuite ' + ' '.join(f'{k}=\"{v}\"' for k,v in attrs.items()) + '/>')\n"
                "sys.exit(0)\n",
                encoding="utf-8",
            )
            gradlew.chmod(0o755)
            gate = root / "gate.py"
            gate.write_text((ROOT / "scripts/ci/run_identity_integration_gate.py").read_text(encoding="utf-8"), encoding="utf-8")
            for mode, expected in (("success", 0), ("missing", 1), ("empty", 1), ("skipped", 1), ("failed", 1)):
                (root / "mode").write_text(mode, encoding="utf-8")
                evidence = root / f"{mode}.json"
                result = subprocess.run(["python3", str(gate), "--root", str(root), "--source-sha", sha, "--evidence", str(evidence)], cwd=root, capture_output=True)
                self.assertEqual(result.returncode, expected, mode)
                if mode == "success":
                    report = json.loads(evidence.read_text())
                    self.assertEqual(set(report["components"]), set(services))


if __name__ == "__main__":
    unittest.main()
