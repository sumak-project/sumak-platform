"""SCRUM-305: private Telegram link path and the in-place QA n8n host update."""
import pathlib
import re
import shutil
import subprocess
import unittest

from scripts.qa.n8n_link_update import TARGETS, render

ROOT = pathlib.Path(__file__).resolve().parents[1]
MODULE = (ROOT / "infra/modules/n8n-link-path/main.tf").read_text(encoding="utf-8")
QA_ROOT = (ROOT / "infra/accounts/sumak-qa/us-east-1/qa/n8n/main.tf").read_text(encoding="utf-8")
TEMPLATE = (ROOT / "infra/modules/n8n-host/user-data.sh.tftpl").read_text(encoding="utf-8")


def rendered_bootstrap():
    return re.sub(r"\$\{[a-z0-9_]+\}", "QUJD", TEMPLATE)


class LinkPathTest(unittest.TestCase):
    def test_load_balancer_is_internal_and_only_the_n8n_group_reaches_it(self):
        self.assertRegex(MODULE, r"(?m)^  internal\s+= true$")
        self.assertNotIn("cidr_ipv4", MODULE)
        self.assertNotIn("0.0.0.0/0", MODULE)
        self.assertIn("client_security_group_id = module.n8n.security_group_id", QA_ROOT)

    def test_node_port_matches_the_deployer(self):
        deployer = (ROOT / "scripts/sumak/deploy.py").read_text(encoding="utf-8")
        port = re.search(r"TELEGRAM_LINK_NODE_PORT = (\d+)", deployer)[1]
        variables = (ROOT / "infra/modules/n8n-link-path/variables.tf").read_text(encoding="utf-8")
        self.assertRegex(variables, r'(?s)variable "node_port".*?default\s+= ' + port)

    def test_host_polls_only_where_the_url_parameter_exists(self):
        self.assertIn('link_url=$(parameter telegram-link-url 2>/dev/null) || link_url=""', TEMPLATE)
        self.assertIn("SUMAK_TELEGRAM_POLLING=$polling", TEMPLATE)
        self.assertIn('name  = "/sumak/qa/n8n/telegram-link-url"', QA_ROOT)


class HostUpdateTest(unittest.TestCase):
    def test_updates_only_n8n_and_never_nginx_or_the_database(self):
        script = render(rendered_bootstrap())
        for target in TARGETS:
            self.assertIn("> " + target, script)
        self.assertIn("up -d --no-deps --force-recreate n8n", script)
        for untouched in ("> /opt/sumak/n8n/default", "> /opt/sumak/n8n/nginx", "systemctl", "compose --env-file /run/sumak-n8n/compose.env down"):
            self.assertNotIn(untouched, script)
        bash = shutil.which("bash")
        subprocess.run([bash, "-n"], input=script, text=True, check=True)

    def test_rejects_a_bootstrap_script_without_the_link_path(self):
        with self.assertRaises(ValueError):
            render("#!/bin/bash\n")


if __name__ == "__main__":
    unittest.main()
