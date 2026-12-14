"""Independent QA n8n runtime configuration checks."""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
QA = ROOT / "infra/accounts/sumak-qa/us-east-1/qa"
PROD = ROOT / "infra/accounts/sumak-prod-core/us-east-1/prod"
INTEGRATION = ROOT / "integration/n8n"


class N8nEnvironmentTest(unittest.TestCase):
    def test_qa_has_own_active_root(self):
        text = (QA / "n8n/main.tf").read_text(encoding="utf-8")
        self.assertIn('environment      = "QA"', text)
        self.assertIn('name_prefix      = "sumak-qa-n8n"', text)
        self.assertRegex(text, r"(?m)^\s*activate_service\s*=\s*true$")

    def test_qa_and_prod_roots_are_independent_and_active(self):
        for path in (QA / "n8n/main.tf", PROD / "n8n/main.tf"):
            text = path.read_text(encoding="utf-8")
            self.assertRegex(text, r"(?m)^\s*activate_service\s*=\s*true$")
        # Retained legacy Terraform root is intentionally excluded from CLI roots.
        self.assertTrue((QA / "n8n-connectivity/main.tf").is_file())

    def test_shared_renderer_is_absent(self):
        self.assertFalse((INTEGRATION / "deploy/render-workflow.js").exists())

    def test_deployment_sets_every_workflow_environment_setting(self):
        compose = (INTEGRATION / "deploy/docker-compose.yml").read_text(encoding="utf-8")
        export = (INTEGRATION / "workflows/sumak-notify-telegram.json").read_text(encoding="utf-8")
        for name in set(re.findall(r"\$env\.([A-Z0-9_]+)", export)) - {
            "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL", "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY",
            "SUMAK_TELEGRAM_TEST_CHAT_ID", "TELEGRAM_BOT_TOKEN",
        }:
            if name != "SUMAK_NOTIFY_STATE_DIR":
                self.assertRegex(compose, rf"(?m)^      {name}: ")

    def test_start_scripts_do_not_unset_workflow_environment(self):
        for script in (INTEGRATION / "deploy/start.sh", INTEGRATION / "start.sh"):
            self.assertNotRegex(script.read_text(encoding="utf-8"), r"(?m)^\s*unset\s")

    def test_proxy_routes_only_notification_posts_and_denies_other_paths(self):
        site = (INTEGRATION / "deploy/default.conf.template").read_text(encoding="utf-8")
        self.assertEqual(
            re.findall(r'^\s+"(\S+)" 1;$', site, re.MULTILINE),
            ["POST:/hooks/v1/notify-telegram"],
        )
        self.assertIn("if ($notify_route = 0) {\n\t\t\treturn 404;", site)

    def test_host_images_are_pinned_by_digest(self):
        compose = (INTEGRATION / "deploy/docker-compose.yml").read_text(encoding="utf-8")
        images = re.findall(r"^\s+image: (\S+)$", compose, re.MULTILINE)
        self.assertEqual(len(images), 3)
        for image in images:
            self.assertRegex(image, r":[^@]+@sha256:[0-9a-f]{64}$")

    def test_postgres_execution_metadata_volume_is_volatile_tmpfs(self):
        compose = (INTEGRATION / "deploy/docker-compose.yml").read_text(encoding="utf-8")
        self.assertIn("- postgres-data-volatile:/var/lib/postgresql/data", compose)
        match = re.search(r"(?ms)^  postgres-data-volatile:\n((?:    .*\n)+)", compose)
        self.assertIsNotNone(match, "execution metadata volume must be declared")
        volume = match.group(1)
        self.assertRegex(volume, r"(?m)^    driver: local$")
        self.assertRegex(volume, r"(?m)^    driver_opts:$")
        self.assertRegex(volume, r"(?m)^      type: tmpfs$")
        self.assertRegex(volume, r"(?m)^      device: tmpfs$")


if __name__ == "__main__":
    unittest.main()
