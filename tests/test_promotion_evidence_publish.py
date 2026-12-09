import unittest
from pathlib import Path


class PromotionEvidencePublishTest(unittest.TestCase):
    def test_publishes_only_validated_dev_commit_evidence(self):
        root = Path(__file__).resolve().parents[1]
        text = (root / ".github/workflows/promotion-evidence-publish.yml").read_text(encoding="utf-8")
        self.assertIn("if: github.ref == 'refs/heads/dev'", text)
        self.assertIn('--expected-commit "$GITHUB_SHA"', text)
        self.assertLess(text.index("validate_promotion.py"), text.index("upload-artifact"))
        self.assertIn("name: promotion-evidence-${{ github.sha }}", text)


if __name__ == "__main__":
    unittest.main()
