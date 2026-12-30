"""QA wiring checks for registry-svc and the voting-domain services (SCRUM-417)."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
QA = ROOT / "infra/accounts/sumak-qa/us-east-1/qa"
SERVICES = ("registry-svc", "vote-eligibility-svc", "vote-ballot-svc", "vote-tally-svc")


class VotingQaWiringTest(unittest.TestCase):
    def test_values_ecr_and_headless_per_service(self):
        ecr = (QA / "ecr/main.tf").read_text()
        headless = (ROOT / "infra/k8s/qa/grpc-headless.yaml").read_text()
        for svc in SERVICES:
            with self.subTest(service=svc):
                values = (ROOT / f"config/qa/{svc}-values.yaml").read_text()
                self.assertIn(f"fullnameOverride: {svc}", values)
                self.assertIn(f"existingConfigMap: {svc}-env", values)
                self.assertIn(f"existingSecret: {svc}-db", values)
                self.assertIn(f"/sumak/qa/{svc}", values)
                self.assertIn(f'repository_name = "sumak/qa/{svc}"', ecr)
                self.assertIn(f"{svc}-headless", headless)
                self.assertTrue((ROOT / f"services/{svc}/Dockerfile").is_file())

    def test_secret_owners_keep_separate_stores(self):
        source = (QA / "postgresql/main.tf").read_text()
        for owner in ("registry", "vote-eligibility", "ballot", "vote-tally"):
            self.assertIn(f'"{owner}"', source)

    def test_registry_pepper_secret_is_generated_unrotated_and_not_exported(self):
        main = (QA / "postgresql/main.tf").read_text()
        self.assertIn('name                    = "sumak/qa/registry/pepper"', main)
        self.assertIn("recovery_window_in_days = 0", main)
        self.assertIn("aws_secretsmanager_random_password", main)
        self.assertIn("ignore_changes = [secret_string]", main)
        outputs = (QA / "postgresql/outputs.tf").read_text()
        self.assertIn("registry_pepper_secret_name", outputs)
        self.assertNotIn("random_password", outputs)

    def test_no_otel_setting_for_the_urna(self):
        values = (ROOT / "config/qa/vote-ballot-svc-values.yaml").read_text()
        self.assertNotIn("OTEL", values)


if __name__ == "__main__":
    unittest.main()
