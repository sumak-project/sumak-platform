"""Safety boundaries of the PROD continuous delivery workflows."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
INFRA = (ROOT / ".github/workflows/cd-prod-infra.yml").read_text(encoding="utf-8")
IMAGES = (ROOT / ".github/workflows/cd-prod-images.yml").read_text(encoding="utf-8")


class CdProdWorkflowTests(unittest.TestCase):
    def test_manual_only_from_prod_and_disabled_by_default(self):
        for source in (INFRA, IMAGES):
            self.assertIn("workflow_dispatch:", source)
            self.assertNotRegex(source, r"(?m)^\s{2}(push|pull_request|pull_request_target|schedule):")
            self.assertIn(
                "if: github.ref == 'refs/heads/prod' && vars.SUMAK_PROD_DEPLOY_ENABLED == 'true'",
                source,
            )

    def test_every_write_waits_for_the_prod_reviewer(self):
        apply_job = INFRA.split("\n  apply:\n")[1]
        self.assertIn("environment: prod-promotion-approval", apply_job)
        self.assertIn("environment: prod-promotion-approval", IMAGES)
        self.assertNotIn("terraform", IMAGES)

    def test_only_the_saved_plan_is_applied_and_it_is_not_published(self):
        applies = re.findall(r"(?m)^\s+terraform .* apply .*$", INFRA)
        self.assertEqual(len(applies), 1)
        self.assertIn('apply "$RUNNER_TEMP/plan.tfplan"', applies[0])
        self.assertNotIn("-auto-approve", INFRA)
        self.assertNotIn("upload-artifact", INFRA)

    def test_images_are_promoted_by_digest_and_actions_are_pinned(self):
        self.assertIn("--preserve-digests", IMAGES)
        self.assertNotRegex(IMAGES, r"docker (build|buildx)")
        for source in (INFRA, IMAGES):
            for reference in re.findall(r"(?m)^\s*uses:\s*([^\s#]+)", source):
                self.assertRegex(reference, r"@[0-9a-f]{40}$")


if __name__ == "__main__":
    unittest.main()
