#!/usr/bin/env python3
"""Guardrails ensuring DEV deployment scripts are safely environment-parametric."""
from __future__ import annotations

import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
SCRIPTS = ("deploy_dev_service.sh", "deploy_dev_platform.sh", "bootstrap_dev_database.sh")


class QaEnvParametrizationTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sources = {name: (REPO / "scripts/dev" / name).read_text(encoding="utf-8")
                       for name in SCRIPTS}

    def test_environment_defaults_preserve_dev(self):
        for name, source in self.sources.items():
            with self.subTest(script=name):
                self.assertRegex(source, r'env_name="\$\{SUMAK_ENV:-dev\}"')
                self.assertRegex(source, r'account="\$\{SUMAK_ACCOUNT_ID:-632080579751\}"')
                self.assertIn("SUMAK_PROFILE", source)
                self.assertIn('profile="${SUMAK_PROFILE:-${AWS_PROFILE:-}}"', source)
                if name != "bootstrap_dev_database.sh":
                    self.assertRegex(source, r'region="\$\{SUMAK_REGION:-us-east-1\}"')
                    self.assertRegex(source, r'namespace="\$\{SUMAK_NAMESPACE:-sumak-\$env_name\}"')

    def test_resource_namespaces_are_derived_from_environment(self):
        expectations = {
            "deploy_dev_service.sh": ("rds-core-$env_name", "sumak/$env_name",
                                      "config/$env_name", "sumak-$env_name",
                                      "SUMAK_ENVIRONMENT=$env_name"),
            "deploy_dev_platform.sh": ("sumak/$env_name", "infra/k8s/$env_name",
                                       "sumak-$env_name"),
            "bootstrap_dev_database.sh": ("rds-core-$env_name",
                                          "infra/accounts/sumak-$env_name/us-east-1/$env_name",
                                          "sumak-$env_name"),
        }
        for name, source in self.sources.items():
            with self.subTest(script=name):
                for expected in expectations[name]:
                    self.assertIn(expected, source)
                self.assertIn('== "$account"', source)

    def test_security_checks_and_secret_handling_are_preserved(self):
        for name, source in self.sources.items():
            with self.subTest(script=name):
                self.assertIn("set -euo pipefail", source)
                self.assertNotRegex(source, r'(?i)echo\s+.*(?:password|token|secret_value|credential)')
        service = self.sources["deploy_dev_service.sh"]
        platform = self.sources["deploy_dev_platform.sh"]
        self.assertIn('[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]]', service)
        self.assertIn('[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]]', platform)
        self.assertIn('== https://*', service)
        self.assertIn("sslmode=require", service)
        self.assertIn("sslmode=verify-full", self.sources["bootstrap_dev_database.sh"])


if __name__ == "__main__":
    unittest.main()
