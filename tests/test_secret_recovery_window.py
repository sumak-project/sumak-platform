"""QA must rebuild after a teardown without waiting for Secrets Manager recovery windows; PROD keeps them."""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
MODULE = ROOT / "infra/modules/private-postgresql-capacity"
CALLERS = {env: ROOT / f"infra/accounts/{acct}/us-east-1/{env}/postgresql/main.tf"
           for env, acct in (("dev", "sumak-dev"), ("qa", "sumak-qa"), ("prod", "sumak-prod-core"))}


class SecretRecoveryWindowTest(unittest.TestCase):
    def test_module_exposes_a_validated_recovery_window_defaulting_to_seven_days(self):
        text = (MODULE / "variables.tf").read_text()
        block = text.split('variable "secret_recovery_window_in_days"', 1)[1].split("\nvariable ", 1)[0]
        self.assertIn("default     = 7", block)
        self.assertRegex(block, r"validation")
        self.assertIn("== 0", block)

    def test_secret_resource_uses_the_variable_not_a_literal(self):
        main = (MODULE / "main.tf").read_text()
        self.assertIn("recovery_window_in_days = var.secret_recovery_window_in_days", main)
        self.assertNotRegex(main, r"recovery_window_in_days\s*=\s*\d")

    def test_only_qa_disables_the_window(self):
        for env, path in CALLERS.items():
            match = re.search(r"secret_recovery_window_in_days\s*=\s*(\d+)", path.read_text())
            if env == "qa":
                self.assertIsNotNone(match)
                self.assertEqual(match.group(1), "0")
            else:
                self.assertTrue(match is None or int(match.group(1)) >= 7, env)


if __name__ == "__main__":
    unittest.main()
