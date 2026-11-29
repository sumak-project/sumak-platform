#!/usr/bin/env python3
"""Regression policy tests for the Identity integration evidence gate."""

from __future__ import annotations

import re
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
            if path.is_file()
        )
        for service in ("identity-svc", "config-svc"):
            with self.subTest(service=service):
                self.assertIn(f":services:{service}:integrationTest", source)
        self.assertIn("source_sha", source)
        self.assertIn("BLOCKED_CONTRACT", source)
        self.assertIn("NOT_RUN", source)

    def test_ci_invokes_exact_identity_integration_command(self):
        content = "\n".join(
            path.read_text(encoding="utf-8")
            for path in sorted(WORKFLOWS.glob("*"))
            if path.is_file()
        )
        self.assertIn(":services:identity-svc:integrationTest --no-daemon", content)

    def test_evidence_runner_and_workflow_bind_sha_and_fail_closed(self):
        candidates = list((ROOT / "scripts").rglob("*integration*"))
        candidates += list(WORKFLOWS.glob("*integration*"))
        source = "\n".join(
            path.read_text(encoding="utf-8")
            for path in candidates
            if path.is_file()
        )
        self.assertRegex(source, r"(?i)(source_sha|commit).{0,120}40")
        self.assertIn(":services:identity-svc:integrationTest --no-daemon", source)
        for required in ("exit_status", "observed_result", "evidence"):
            self.assertIn(required, source)
        self.assertRegex(source, r"(?i)exit.{0,100}==\s*0.{0,150}PASS")

    def test_missing_broker_is_blocked_and_cannot_pass_overall_gate(self):
        candidates = list((ROOT / "scripts").rglob("*integration*"))
        candidates += list(WORKFLOWS.glob("*integration*"))
        source = "\n".join(
            path.read_text(encoding="utf-8")
            for path in candidates
            if path.is_file()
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
        for status in ("BLOCKED", "NOT_RUN"):
            self.assertIn(status, source)


if __name__ == "__main__":
    unittest.main()
