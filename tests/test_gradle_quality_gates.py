#!/usr/bin/env python3
"""Static policy checks for the Gradle formatting and verification gates."""

from __future__ import annotations

import unittest
from pathlib import Path
import contextlib
import importlib.util
import io
import json
import tempfile
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/pr-validation.yml"


class GradleQualityGateTests(unittest.TestCase):
    def test_shared_java_conventions_apply_spotless_and_bind_formatting_to_check(self):
        conventions = (
            ROOT / "build-logic/src/main/kotlin/sumak.java-conventions.gradle.kts"
        ).read_text(encoding="utf-8")

        self.assertRegex(
            conventions,
            r'(?m)^\s*id\(["\']com\.diffplug\.spotless["\']\)',
            "Shared Java conventions must apply Spotless to modules",
        )
        self.assertRegex(
            conventions,
            r"(?s)spotless\s*\{.*?java\s*\{.*?googleJavaFormat",
            "Spotless must configure Java formatting",
        )
        self.assertRegex(
            conventions,
            r'ratchetFrom\(["\']origin/dev["\']\)',
            "Spotless must limit formatting checks to changes since origin/dev",
        )

    def test_pull_request_checkout_fetches_history_for_spotless_baseline(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")

        self.assertRegex(
            workflow,
            r"(?s)actions/checkout@.*?fetch-depth:\s*0\b",
            "The PR checkout must fetch history for the origin/dev formatting baseline",
        )
    def test_root_check_aggregates_each_subproject_check(self):
        root_build = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")

        self.assertRegex(
            root_build,
            r"(?s)subprojects\s*\{.*?rootProject\.tasks\.named\(['\"]check['\"]\)"
            r".*?dependsOn\s*\(\s*tasks\.named\(['\"]check['\"]\)\s*\)",
            "Root check must depend on every subproject check",
        )

    def test_architecture_boundary_gate_rejects_production_project_dependencies(self):
        conventions = (
            ROOT / "build-logic/src/main/kotlin/sumak.java-conventions.gradle.kts"
        ).read_text(encoding="utf-8")
        self.assertIn('tasks.register("architectureBoundaryCheck")', conventions)
        self.assertRegex(
            conventions,
            r'(?s)setOf\("api",\s*"implementation",\s*"compileOnly",\s*"runtimeOnly"\).*?'
            r"configuration\.allDependencies.*?withType\(ProjectDependency::class\.java\)",
        )
        self.assertRegex(
            conventions,
            r'(?s)if \(violations\.isNotEmpty\(\)\).*?throw GradleException',
        )
        self.assertRegex(
            conventions,
            r'(?s)tasks\.named\("check"\).*?dependsOn\(architectureBoundaryCheck\)',
        )

    def test_architecture_boundary_gate_has_opt_in_negative_fixture(self):
        conventions = (
            ROOT / "build-logic/src/main/kotlin/sumak.java-conventions.gradle.kts"
        ).read_text(encoding="utf-8")
        self.assertIn(
            'gradleProperty("architectureBoundaryCheck.injectProjectDependency")',
            conventions,
        )
        self.assertIn("[negative test]", conventions)

    def test_test_suite_reuses_promotion_integration_and_uploads_unit_reports(self):
        suite = (ROOT / ".github/workflows/test-suite.yml").read_text(encoding="utf-8")
        self.assertIn("uses: ./.github/workflows/promotion-integration-gate.yml", suite)
        self.assertIn("name: unit-reports-${{ env.SOURCE_SHA }}", suite)
        self.assertIn("tests/e2e/summary.py unit", suite)

    def test_summary_main_reports_failure_when_any_component_is_missing(self):
        spec = importlib.util.spec_from_file_location("e2e_summary", ROOT / "tests/e2e/summary.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        with patch.object(module, "unit", return_value=(["NOT_RUN: missing component"], False)):
            output = io.StringIO()
            with patch("sys.argv", ["summary.py", "unit"]), contextlib.redirect_stdout(output):
                # The command-line entry point currently exposes its return code;
                # invoke main and assert the rendered missing evidence.
                self.assertEqual(module.main(), 1)
            self.assertIn("NOT_RUN", output.getvalue())

    def test_summary_main_summarizes_every_component(self):
        spec = importlib.util.spec_from_file_location("e2e_summary", ROOT / "tests/e2e/summary.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            module.REPOSITORY = root
            for component in module.COMPONENTS:
                report = root / component / "build/test-results/test/TEST-unit.xml"
                report.parent.mkdir(parents=True)
                report.write_text('<testsuite tests="2" failures="0" errors="0" skipped="0"/>', encoding="utf-8")
            output = io.StringIO()
            with patch("sys.argv", ["summary.py", "unit"]), contextlib.redirect_stdout(output):
                self.assertEqual(module.main(), 0)
            self.assertEqual(output.getvalue().count("| 2 | 0 | 0 |"), len(module.COMPONENTS))


if __name__ == "__main__":
    unittest.main()
