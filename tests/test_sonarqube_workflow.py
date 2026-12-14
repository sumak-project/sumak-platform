#!/usr/bin/env python3
"""Policy checks for the SonarQube workflow, which runs on a self-hosted runner."""

from __future__ import annotations

import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/sonarqube.yml"


class SonarQubeWorkflowTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = WORKFLOW.read_text(encoding="utf-8")
        cls.triggers = re.search(r"(?ms)^on:\n(.*?)^\S", cls.source).group(1)

    def test_only_trusted_events_reach_the_self_hosted_runner(self):
        events = re.findall(r"(?m)^  (\w+):", self.triggers)
        self.assertEqual(["push", "release", "workflow_dispatch"], events)
        self.assertRegex(self.triggers, r"(?m)^    branches: \[dev\]$")
        self.assertRegex(self.triggers, r"(?m)^    types: \[published\]$")
        self.assertIn("runs-on: [self-hosted, sonar-local]", self.source)

    def test_permissions_are_read_only_and_actions_are_pinned(self):
        self.assertRegex(self.source, r"(?m)^permissions:\n  contents: read\n\n")
        for reference in re.findall(r"(?m)^\s*uses:\s*([^\s#]+)", self.source):
            self.assertRegex(reference, r"^[^@]+@[0-9a-f]{40}$")

    def test_no_failure_is_ignored(self):
        self.assertNotIn("continue-on-error", self.source)
        self.assertNotIn("|| true", self.source)


if __name__ == "__main__":
    unittest.main()
