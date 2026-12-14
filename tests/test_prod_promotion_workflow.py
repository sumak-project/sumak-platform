#!/usr/bin/env python3
"""Policy tests for the QA-to-PROD approval gate."""

from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / ".github/workflows/prod-promotion-gate.yml"


class ProdPromotionWorkflowTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = WORKFLOW.read_text(encoding="utf-8")

    def test_only_pull_requests_targeting_prod_trigger_the_workflow(self):
        trigger = re.search(r"(?ms)^on:\s*\n(.*?)(?=^[^\s]|\Z)", self.source).group(1)
        self.assertRegex(trigger, r"(?m)^\s+branches:\s*\n\s+-\s+prod\s*$")
        self.assertNotRegex(trigger, r"(?m)^\s*(?:push|workflow_dispatch|workflow_call|schedule):")

    def test_evidence_of_the_current_qa_commit_precedes_the_protected_approval(self):
        evidence, approval = self.source.split("manual-prod-approval:")
        self.assertIn('"$HEAD_REF" != "qa"', evidence)
        self.assertIn("validate_promotion.py", evidence)
        self.assertIn('--expected-commit "$HEAD_SHA"', evidence)
        self.assertRegex(approval, r"(?m)^\s+needs:\s*qa-evidence\s*$")
        self.assertRegex(approval, r"(?m)^\s+environment:\s*prod-promotion-approval\s*$")
        self.assertIn("git/ref/heads/qa", approval)

    def test_the_gate_cannot_deploy(self):
        for forbidden in ("secrets.", "aws ", "kubectl", "helm", "write"):
            self.assertNotIn(forbidden, self.source)


if __name__ == "__main__":
    unittest.main()
