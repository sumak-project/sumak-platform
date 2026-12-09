#!/usr/bin/env python3
"""Fail-closed static policy checks for the manual CD workflow."""
import unittest
from pathlib import Path


SOURCE = (Path(__file__).resolve().parents[1] / ".github/workflows/cd-deploy.yml").read_text(encoding="utf-8")


class CdDeployWorkflowTests(unittest.TestCase):
    def test_manual_only_with_explicit_authorization_and_digest(self):
        self.assertNotRegex(SOURCE, r"(?m)^  (?:push|pull_request|schedule|workflow_run):")
        for value in ("DEPLOY-DEV", "DEPLOY-QA", "DEPLOY-PROD", "^sha256:[0-9a-f]{64}$"):
            self.assertIn(value, SOURCE)

    def test_tests_gate_deployment_and_environments_require_approval(self):
        self.assertIn("needs: validate", SOURCE)
        self.assertIn("needs: tests", SOURCE)
        self.assertIn("./gradlew check", SOURCE)
        self.assertIn("'qa-promotion-approval'", SOURCE)
        self.assertIn("'prod-promotion-approval'", SOURCE)

    def test_prod_is_disabled_by_default(self):
        self.assertIn('"$SUMAK_PROD_DEPLOY_ENABLED" != "true"', SOURCE)

    def test_account_digest_and_existing_release_are_checked(self):
        for command in ("aws sts get-caller-identity", "aws ecr describe-images",
                        "AWS-StartPortForwardingSessionToRemoteHost", "helm status", "--atomic"):
            self.assertIn(command, SOURCE)

    def test_workflow_never_writes_configuration_or_secrets(self):
        for command in ("kubectl apply", "kubectl create", "kubectl patch", "secretsmanager"):
            self.assertNotIn(command, SOURCE)


if __name__ == "__main__":
    unittest.main()
