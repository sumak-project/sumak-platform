"""SCRUM-296: QA and PROD ECR roots declare the repositories of scripts/sumak/images.py (app + n8n, SCRUM-300)."""
import re
import sys
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "scripts" / "sumak"))
import images  # noqa: E402

PROD = set(__import__("json").loads((REPO_ROOT / "config/release/prod-images.json").read_text()))


def declared(env, account):
    base = REPO_ROOT / "infra/accounts" / account / "us-east-1" / env
    text = "".join((base / r / "main.tf").read_text() for r in ("ecr", "ecr-platform"))
    return set(re.findall(r'repository_name\s*=\s*"sumak/' + env + r'/([a-z0-9-]+)"', text))


class EcrRepositoriesTest(unittest.TestCase):
    def test_prod_repositories_match_release_inventory(self):
        account = "sumak-prod-core"
        self.assertEqual(declared("prod", account), PROD | {"n8n", "n8n-postgres", "n8n-nginx"})

    def test_images_list_matches(self):
        self.assertTrue(PROD <= set(images.IMAGE_NAMES))

    def test_prod_tags_and_split(self):
        base = REPO_ROOT / "infra/accounts/sumak-prod-core/us-east-1/prod"
        ecr = (base / "ecr/main.tf").read_text()
        plat = (base / "ecr-platform/main.tf").read_text()
        for n in ("identity-svc", "config-svc", "citizen-profile-svc"):
            self.assertIn('"sumak/prod/' + n + '"', ecr)
        for n in ("keycloak", "kafka", "api-gateway", "bff-admin"):
            self.assertIn('"sumak/prod/' + n + '"', plat)
        self.assertNotIn('Environment = "qa"', ecr + plat)
        self.assertNotIn("notification-svc", ecr + plat)
        self.assertNotIn('"sumak/prod/rabbitmq"', ecr + plat)
        self.assertTrue({"n8n", "n8n-postgres", "n8n-nginx"} <= declared("prod", "sumak-prod-core"))


if __name__ == "__main__":
    unittest.main()
