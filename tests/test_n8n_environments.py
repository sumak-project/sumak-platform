"""The second-environment workflow is derived from the export with its own settings."""

import json
import pathlib
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1] / "integration/n8n"
EXPORT = ROOT / "workflows/sumak-notify-telegram.json"


class DeployedSettingsTest(unittest.TestCase):
    def test_deployment_sets_every_unscoped_setting_the_workflow_reads(self):
        compose = (ROOT / "deploy/docker-compose.yml").read_text(encoding="utf-8")
        for name in set(re.findall(r"\$env\.([A-Z0-9_]+)", EXPORT.read_text(encoding="utf-8"))):
            if name != "SUMAK_NOTIFY_STATE_DIR":
                self.assertRegex(compose, rf"(?m)^      {name}: ")

    def test_start_script_unsets_nothing_the_workflow_reads(self):
        for script in (ROOT / "deploy/start.sh", ROOT / "start.sh"):
            self.assertNotRegex(script.read_text(encoding="utf-8"), r"(?m)^\s*unset\s")


@unittest.skipUnless(shutil.which("node"), "node is required")
class RenderWorkflowTest(unittest.TestCase):
    def setUp(self):
        with tempfile.TemporaryDirectory() as directory:
            target = pathlib.Path(directory) / "qa.json"
            subprocess.run(
                ["node", str(ROOT / "deploy/render-workflow.js"), str(EXPORT), "QA", str(target)],
                check=True,
            )
            self.text = target.read_text(encoding="utf-8")
        self.workflow = json.loads(self.text)

    def test_has_its_own_identity_and_webhook_path(self):
        self.assertEqual(self.workflow["id"], "sumakNotifyTgQA")
        webhook = self.workflow["nodes"][0]
        self.assertEqual(webhook["parameters"]["path"], "v1/qa/notify-telegram")
        self.assertNotEqual(webhook["webhookId"], "sumak-notify-telegram-v1")

    def test_reads_no_setting_of_the_first_environment(self):
        names = set(re.findall(r"\$env\.([A-Z0-9_]+)", self.text))
        self.assertEqual({n for n in names if not n.startswith("QA_")}, {"TELEGRAM_API_BASE_URL"})
        self.assertNotIn("'/home/node/.n8n/sumak-notify'", self.text)

    def test_compose_and_proxy_serve_it(self):
        compose = (ROOT / "deploy/docker-compose.yml").read_text(encoding="utf-8")
        for name in set(re.findall(r"\$env\.(QA_[A-Z0-9_]+)", self.text)):
            if name != "QA_SUMAK_NOTIFY_STATE_DIR":
                self.assertIn(f"{name}: ${{{name}:-}}", compose)
        self.assertIn('"POST:/hooks/v1/qa/notify-telegram" 1;', (ROOT / "deploy/default.conf.template").read_text())

    def test_public_https_site_sends_hsts(self):
        site = (ROOT / "deploy/default.conf.template").read_text(encoding="utf-8")
        https_site = site[site.index("acme_certificate letsencrypt;") :]
        self.assertIn('add_header Strict-Transport-Security "max-age=31536000" always;', https_site)

    def test_public_sites_send_policy_headers_on_error_pages(self):
        site = (ROOT / "deploy/default.conf.template").read_text(encoding="utf-8")
        for header in ("Content-Security-Policy", "Permissions-Policy"):
            self.assertEqual(len(re.findall(rf'^\tadd_header {header} "[^"]+" always;$', site, re.MULTILINE)), 2)

    def test_proxy_routes_only_the_notification_posts(self):
        site = (ROOT / "deploy/default.conf.template").read_text(encoding="utf-8")
        self.assertEqual(
            re.findall(r'^\s+"(\S+)" 1;$', site, re.MULTILINE),
            ["POST:/hooks/v1/notify-telegram", "POST:/hooks/v1/qa/notify-telegram"],
        )
        self.assertIn("if ($notify_route = 0) {\n\t\t\treturn 404;", site)

    def test_host_images_are_pinned_by_digest(self):
        compose = (ROOT / "deploy/docker-compose.yml").read_text(encoding="utf-8")
        images = re.findall(r"^\s+image: (\S+)$", compose, re.MULTILINE)
        self.assertEqual(len(images), 3)
        for image in images:
            self.assertRegex(image, r":[^@]+@sha256:[0-9a-f]{64}$")


if __name__ == "__main__":
    unittest.main()
