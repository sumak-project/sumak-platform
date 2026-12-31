"""Static checks for the api-gateway and bff-admin DEV and QA deployment files."""
import re
import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "infra/accounts"))
from sync_accounts import load_accounts  # noqa: E402


ROOT = Path(__file__).resolve().parents[1]
ACCOUNTS = {"dev": "183172833766", "qa": load_accounts()["sumak-qa"]}
SHARED_N8N_PROFILE = "sumak-dev-integration"
GATEWAY_NODE_PORTS = {"dev": "30443", "qa": "30444"}


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


class EdgeDeployBoundariesTest(unittest.TestCase):
    def test_values_are_digest_pinned_to_the_environment_registry(self):
        for env, account in ACCOUNTS.items():
            for component in ("api-gateway", "bff-admin"):
                with self.subTest(env=env, component=component):
                    values = read(f"config/{env}/{component}-values.yaml")
                    self.assertIn(
                        f"repository: {account}.dkr.ecr.us-east-1.amazonaws.com/sumak/{env}/{component}\n",
                        values,
                    )
                    self.assertIn("digest: sha256:" + "0" * 64, values)
                    self.assertNotRegex(values, r"(?m)^\s*tag\s*:")

    def test_only_the_gateway_has_a_node_port_and_it_serves_tls(self):
        for env, port in GATEWAY_NODE_PORTS.items():
            with self.subTest(env=env):
                gateway = read(f"config/{env}/api-gateway-values.yaml")
                self.assertRegex(gateway, rf"(?m)^  nodePort: {port}$")
                self.assertIn("tlsSecret: api-gateway-tls", gateway)
                self.assertEqual(len(re.findall(r"(?m)^    scheme: HTTPS$", gateway)), 3)
                self.assertNotIn("NodePort", read(f"config/{env}/bff-admin-values.yaml"))

    def test_scripts_check_the_account_and_keep_environments_apart(self):
        for env, account in ACCOUNTS.items():
            with self.subTest(env=env):
                script = read(f"scripts/{env}/deploy_{env}_edge.sh")
                if env == "qa":
                    # SCRUM-154 scoped exception: one non-production n8n instance.
                    script = script.replace(SHARED_N8N_PROFILE, "")
                self.assertIn(f"== {account} ]]", script)
                for other, other_account in ACCOUNTS.items():
                    # DEV is local-only and may share an account with QA (SCRUM-242).
                    if other != env and other_account != account:
                        self.assertNotIn(other_account, script)
                        self.assertNotIn(f"sumak-{other}", script)
                self.assertIn("GATEWAY_OIDC_AUDIENCE=identity-svc", script)
                self.assertIn("BFF_ADMIN_OIDC_AUDIENCE=identity-svc", script)
                for service in ("identity", "config"):
                    self.assertIn(f"dns:///{service}-svc-headless.$domain:9090", script)

    def test_grpc_targets_are_headless_services(self):
        for env in ACCOUNTS:
            with self.subTest(env=env):
                manifest = read(f"infra/k8s/{env}/grpc-headless.yaml")
                # QA also exposes notification-svc, incident-svc, geo-svc, works-svc, budget-svc and media-svc to bff-admin.
                expected = 13 if env == "qa" else 2
                self.assertEqual(manifest.count("clusterIP: None"), expected)
                self.assertEqual(manifest.count(f"namespace: sumak-{env}"), expected)

    def test_chart_disables_service_links(self):
        # A Service named bff-admin would otherwise inject BFF_ADMIN_PORT=tcp://...
        self.assertIn("\nenableServiceLinks: false\n", read("infra/helm/service/values.yaml"))
        self.assertIn(
            "enableServiceLinks: {{ .Values.enableServiceLinks }}",
            read("infra/helm/service/templates/deployment.yaml"),
        )

    def test_platform_ecr_roots_declare_both_repositories(self):
        for env in ACCOUNTS:
            with self.subTest(env=env):
                root = read(f"infra/accounts/sumak-{env}/us-east-1/{env}/ecr-platform/main.tf")
                for component in ("api-gateway", "bff-admin"):
                    self.assertIn(f'repository_name = "sumak/{env}/{component}"', root)


if __name__ == "__main__":
    unittest.main()
