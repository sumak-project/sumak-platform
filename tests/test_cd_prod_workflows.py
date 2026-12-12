"""Safety boundaries of the PROD continuous delivery workflows."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
INFRA = (ROOT / ".github/workflows/cd-prod-infra.yml").read_text(encoding="utf-8")
IMAGES = (ROOT / ".github/workflows/cd-prod-images.yml").read_text(encoding="utf-8")
PROBE = ".github/workflows/cd-probe.yml"


class CdProdWorkflowTests(unittest.TestCase):
    def test_deploy_workflows_use_only_the_shared_probe_workflow(self):
        expected = {
            ".github/workflows/cd-env.yml",
            ".github/workflows/cd-deploy.yml",
            ".github/workflows/cd-prod-infra.yml",
            ".github/workflows/cd-prod-images.yml",
        }
        workflows = ROOT / ".github/workflows"
        actual = {
            str(path.relative_to(ROOT))
            for path in workflows.glob("*.yml")
            if PROBE in path.read_text(encoding="utf-8")
        }
        self.assertEqual(actual, expected)
        for path in expected:
            source = (ROOT / path).read_text(encoding="utf-8")
            local_uses = re.findall(r"(?m)^\s*-\s*uses:\s*(\S+)|^\s+uses:\s*(\S+)", source)
            self.assertIn("./.github/workflows/cd-probe.yml",
                          [entry for pair in local_uses for entry in pair if entry], path)
            for reference in re.findall(r"(?m)^\s*-\s*uses:\s*(\S+)|^\s+uses:\s*(\S+)", source):
                for ref in reference:
                    if ref and ref.startswith("./"):
                        self.assertEqual(ref, "./.github/workflows/cd-probe.yml", path)

    def test_cd_env_has_qa_prod_push_and_sumak_deploy_dispatch(self):
        source = (ROOT / ".github/workflows/cd-env.yml").read_text(encoding="utf-8")
        self.assertRegex(source, r"(?s)branches:\s*\[\s*qa\s*,\s*prod\s*\]")
        self.assertIn("workflow_dispatch:", source)
        self.assertIn("./sumak deploy", source)
        self.assertIn("artifact_digests", source)
        self.assertIn("ready == 'true'", source)
        self.assertNotRegex(source, r"(?i)\b(terraform|pytest|unittest|gradle|docker build|helm upgrade|apply)\b")

    def test_environment_probes_and_deployments_use_only_matching_aws_credentials(self):
        workflows = (
            (".github/workflows/cd-env.yml", "github.ref_name", ("qa", "prod")),
            (".github/workflows/cd-deploy.yml", "inputs.environment", ("dev", "qa", "prod")),
        )
        suffixes = ("ACCESS_KEY_ID", "SECRET_ACCESS_KEY", "SESSION_TOKEN")
        for path, selector, targets in workflows:
            source = (ROOT / path).read_text(encoding="utf-8")
            sections = (
                source.split("  probe:", 1)[1].split("\n  deploy:", 1)[0],
                source.split("  deploy:", 1)[1],
            )
            for section in sections:
                for suffix in suffixes:
                    conditions = " || ".join(
                        f"({selector} == '{target}' && "
                        f"secrets.SUMAK_{target.upper()}_AWS_{suffix})"
                        for target in targets
                    )
                    expected = f"${{{{ {conditions} || '' }}}}"
                    self.assertIn(expected, section, f"{path}: {suffix}")
            self.assertNotRegex(
                source,
                r"secrets\.SUMAK_(?:DEV|QA|PROD)_AWS_"
                r"(?:ACCESS_KEY_ID|SECRET_ACCESS_KEY|SESSION_TOKEN)\s*\|\|",
                path,
            )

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
            for reference in re.findall(r"(?m)^\s*uses:\s*(?!\./)([^\s#]+)", source):
                self.assertRegex(reference, r"@[0-9a-f]{40}$")


if __name__ == "__main__":
    unittest.main()
