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
        self.assertIn("validate_promotion.py", evidence)
        self.assertIn('--expected-commit "$promotion_commit"', evidence)
        self.assertRegex(approval, r"(?m)^\s+needs:\s*qa-evidence\s*$")
        self.assertRegex(approval, r"(?m)^\s+environment:\s*prod-promotion-approval\s*$")
        self.assertIn("git/ref/heads/qa", approval)
        self.assertIn("needs.qa-evidence.outputs.qa_tree", approval)

    def test_only_slice_branches_of_this_repository_are_accepted(self):
        self.assertIn("^promote/prod-[0-9]{2}$", self.source)
        self.assertIn('"$HEAD_REPOSITORY" != "$REPOSITORY"', self.source)
        self.assertIn('"$IS_DRAFT" == "true"', self.source)

    def test_slice_must_be_an_ancestor_of_qa_and_within_the_file_cap(self):
        self.assertIn("compare/${HEAD_SHA}...${current_qa_sha}", self.source)
        self.assertRegex(self.source, r'status" != "identical" && "\$status" != "ahead"')
        self.assertIn('MAX_SLICE_FILES: "80"', self.source)
        self.assertIn("CHANGED_FILES > MAX_SLICE_FILES", self.source)
        self.assertIn("already contained in prod", self.source)

    def test_evidence_commit_must_carry_the_qa_tree(self):
        self.assertIn("Promotion-Commit", self.source)
        self.assertIn('"$qa_tree" != "$evidence_tree"', self.source)

    def test_slice_zero_is_limited_to_the_gate_workflow_itself(self):
        self.assertIn('"$HEAD_REF" == "promote/prod-00"', self.source)
        self.assertIn('"$changed" != ".github/workflows/prod-promotion-gate.yml"', self.source)
        self.assertIn('"$head_blob" != "$qa_blob"', self.source)

    def test_the_gate_cannot_deploy(self):
        for forbidden in ("secrets.", "aws ", "kubectl", "helm", "write"):
            self.assertNotIn(forbidden, self.source)


if __name__ == "__main__":
    unittest.main()
