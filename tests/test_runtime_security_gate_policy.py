#!/usr/bin/env python3
"""Policy checks for the fail-closed deployed runtime-security runner."""

from __future__ import annotations

import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
RUNNER = ROOT / "scripts/ci/run_runtime_security_gate.py"


class RuntimeSecurityGatePolicyTests(unittest.TestCase):
    def test_runner_requires_real_commands_for_each_deployed_component(self):
        source = RUNNER.read_text(encoding="utf-8")
        for required in (
            "--live-oidc-command",
            "--deployed-abac-command",
            "--dast-command",
            "subprocess.run",
            '"status": "NOT_RUN"',
            '"FAIL"',
        ):
            with self.subTest(required=required):
                self.assertIn(required, source)


if __name__ == "__main__":
    unittest.main()
