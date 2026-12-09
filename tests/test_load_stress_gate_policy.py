#!/usr/bin/env python3
"""Fail-closed policy checks for reproducible load/stress evidence."""

from __future__ import annotations

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
RUNNER = ROOT / "scripts/ci/run_load_stress_gate.py"


class LoadStressGatePolicyTests(unittest.TestCase):
    def test_load_runner_executes_reproducible_synthetic_workload(self):
        self.assertTrue(RUNNER.is_file(), "load/stress evidence runner is required")
        source = RUNNER.read_text(encoding="utf-8")
        for required in (
            "source_sha",
            "synthetic_dataset",
            "concurrency",
            "duration",
            "latency",
            "error",
            "resource",
            "k6",
            "docker",
            "--user",
            "max_p95_ms",
            "max_http_error_rate",
        ):
            with self.subTest(required=required):
                self.assertIn(required, source.lower())

    def test_load_runner_records_limits_and_fail_closed_outcomes(self):
        self.assertTrue(RUNNER.is_file(), "load/stress evidence runner is required")
        source = RUNNER.read_text(encoding="utf-8")
        self.assertIn("observed_result", source)
        self.assertIn("BLOCKED_CAPACITY", source)
        self.assertIn("NOT_RUN", source)
        self.assertIn("FAIL", source)
        self.assertIn("resource_observation", source)
        self.assertIn("resource_observation_status", source)
        self.assertRegex(source, r"(?i)(institutional|capacity).{0,160}(not|never|must not)")

    def test_promotion_policy_keeps_load_stress_mandatory(self):
        policy = (ROOT / "config/quality-gates/gate-policy.json").read_text(
            encoding="utf-8"
        )
        self.assertIn('"load_stress"', policy)
        validator_tests = (ROOT / "tests/test_validate_promotion.py").read_text(
            encoding="utf-8"
        )
        self.assertIn('"load_stress"', validator_tests)


if __name__ == "__main__":
    unittest.main()
