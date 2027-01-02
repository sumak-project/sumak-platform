#!/usr/bin/env python3
"""Static, fail-closed boundary checks for the isolated QA runtime."""

from __future__ import annotations

import ipaddress
import re
import unittest
from pathlib import Path

import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "infra/accounts"))
from sync_accounts import load_accounts  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
QA = ROOT / "infra/accounts/sumak-qa/us-east-1/qa"
CONFIG = ROOT / "config/qa"
ACCOUNT_ID = load_accounts()["sumak-qa"]  # single source: infra/accounts-map.yaml
DEV_ACCOUNT_ID = "000000000000"  # DEV is local-only; its literals must not appear in QA


def terraform_blocks(source: str, kind: str) -> list[str]:
    marker = re.compile(rf'{kind}\s+"[^"]+"\s*\{{')
    result = []
    for match in marker.finditer(source):
        depth = 1
        for index in range(match.end(), len(source)):
            depth += (source[index] == "{") - (source[index] == "}")
            if depth == 0:
                result.append(source[match.start():index + 1])
                break
        else:
            raise AssertionError(f"Unclosed {kind} block at offset {match.start()}")
    return result


class QaRuntimeBoundaryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.roots = {
            path.parent.name: "\n".join(
                file.read_text(encoding="utf-8")
                for file in sorted(path.parent.glob("*.tf"))
            )
            for path in QA.glob("*/main.tf")
        }
        cls.all_tf = "\n".join(cls.roots.values())

    def test_qa_roots_are_account_and_environment_isolated(self):
        self.assertTrue(QA.is_dir())
        self.assertTrue(self.roots, "QA Terraform roots must exist")
        for name, source in self.roots.items():
            with self.subTest(root=name):
                if name == "n8n-connectivity":
                    # Legacy root is checked for QA ownership while ignoring its DEV peer references.
                    for shared in ("sumak-dev-integration", "sumak-dev-n8n"):
                        source = source.replace(shared, "")
                self.assertIn(f'allowed_account_ids = ["{ACCOUNT_ID}"]', source)
                self.assertRegex(source, r'(?m)^\s*Environment\s*=\s*"qa"')
                self.assertNotIn(DEV_ACCOUNT_ID, source)
                self.assertNotRegex(source, r"(?i)sumak-dev|rds-core-dev")
        self.assertNotIn("rds-core-dev", self.all_tf)

    def test_qa_network_uses_dedicated_nonoverlapping_cidrs(self):
        source = self.roots["network"]
        self.assertIn('vpc_cidr = "10.20.0.0/16"', source)
        values = re.findall(
            r'(?m)^\s*(?:public_cidr|application_cidr|data_cidr)\s*=\s*"([^"]+)"',
            source,
        )
        self.assertEqual(len(values), 9)
        networks = [ipaddress.ip_network(value, strict=True) for value in values]
        qa_range = ipaddress.ip_network("10.20.0.0/16")
        self.assertTrue(all(network.subnet_of(qa_range) for network in networks))
        for index, network in enumerate(networks):
            self.assertFalse(any(network.overlaps(other) for other in networks[index + 1:]))
        self.assertTrue(all(not network.overlaps(ipaddress.ip_network("10.10.0.0/16"))
                            for network in networks))

    def test_eks_consumes_existing_roles_and_enforces_learner_lab_quotas(self):
        source = self.roots["eks"]
        self.assertIn("cluster_role_arn   = var.cluster_role_arn", source)
        self.assertIn("node_role_arn      = var.node_role_arn", source)
        for forbidden in ("aws_iam_role", "aws_iam_policy", "aws_iam_instance_profile"):
            self.assertEqual(terraform_blocks(source, rf'resource\s+"{forbidden}"'), [])
        variables = (QA / "eks/variables.tf").read_text(encoding="utf-8")
        self.assertIn(ACCOUNT_ID, variables)
        self.assertIn("LabEksClusterRole", variables)
        self.assertIn("LabEksNodeRole", variables)
        self.assertIn("var.root_volume_size >= 20 && var.root_volume_size <= 100", variables)
        node_module = (ROOT / "infra/modules/eks-managed-node-group/main.tf").read_text(
            encoding="utf-8"
        )
        self.assertIn('instance_types  = ["t3.large"]', node_module)
        self.assertIn("min_size     = 3", node_module)
        self.assertIn("desired_size = 3", node_module)
        self.assertIn("max_size     = 3", node_module)
        self.assertIn("volume_type           = \"gp2\"", node_module)

    def test_postgresql_is_private_and_owner_scoped(self):
        source = self.roots["postgresql"]
        self.assertIn('source = "../../../../../modules/private-postgresql-capacity"', source)
        self.assertIn("private_subnet_ids = var.private_data_subnet_ids", source)
        self.assertIn("identity = var.identity_service_security_group_id", source)
        self.assertIn("config   = var.config_service_security_group_id", source)
        module = (ROOT / "infra/modules/private-postgresql-capacity/main.tf").read_text(
            encoding="utf-8"
        )
        self.assertRegex(module, r"(?m)^\s*publicly_accessible\s*=\s*false$")
        self.assertIn("var.private_subnet_ids", module)

    def test_works_svc_values_ecr_and_postgres_owner(self):
        values = (CONFIG / "works-svc-values.yaml").read_text(encoding="utf-8")
        self.assertIn("fullnameOverride: works-svc", values)
        self.assertIn("existingConfigMap: works-svc-env", values)
        self.assertIn("existingSecret: works-svc-db", values)
        self.assertIn(f"{ACCOUNT_ID}.dkr.ecr.us-east-1.amazonaws.com/sumak/qa/works-svc", values)
        self.assertIn("sha256:" + "0" * 64, values)
        self.assertRegex(values, r"(?s)extraPorts:\s*- name: grpc\s*port: 9090")
        self.assertIn('repository_name = "sumak/qa/works-svc"', self.roots["ecr"])
        self.assertRegex(self.roots["postgresql"], r'secret_owners\s*=\s*\[[^\]]*"works"')

    def test_budget_svc_values_ecr_postgres_owner_and_dynamodb_root(self):
        values = (CONFIG / "budget-svc-values.yaml").read_text(encoding="utf-8")
        self.assertIn("existingConfigMap: budget-svc-env", values)
        self.assertIn(f"{ACCOUNT_ID}.dkr.ecr.us-east-1.amazonaws.com/sumak/qa/budget-svc", values)
        self.assertIn('repository_name = "sumak/qa/budget-svc"', self.roots["ecr"])
        self.assertRegex(self.roots["postgresql"], r'secret_owners\s*=\s*\[[^\]]*"budget"')
        table = self.roots["dynamodb"]
        self.assertIn('name         = "sumak_budget_read"', table)
        self.assertIn('hash_key     = "PK"', table)
        self.assertIn('range_key    = "SK"', table)

    def test_qa_helm_images_are_digest_pinned_and_platform_values_exist(self):
        files = sorted(CONFIG.glob("*-values.yaml"))
        self.assertEqual({path.name for path in files}, {
            "api-gateway-values.yaml", "base-service-values.yaml", "bff-admin-values.yaml",
            "config-svc-values.yaml", "identity-svc-values.yaml",
            "citizen-profile-svc-values.yaml", "notification-svc-values.yaml",
            "incident-svc-values.yaml", "geo-svc-values.yaml", "works-svc-values.yaml",
            "budget-svc-values.yaml", "media-svc-values.yaml", "registry-svc-values.yaml",
            "vote-eligibility-svc-values.yaml", "vote-ballot-svc-values.yaml", "vote-tally-svc-values.yaml", "engagement-svc-values.yaml"
        })
        for path in files:
            with self.subTest(file=path.name):
                source = path.read_text(encoding="utf-8")
                digest = re.search(r"(?m)^\s*digest:\s*(\S+)\s*$", source)
                self.assertIsNotNone(digest, "QA image must be configured by digest")
                self.assertRegex(digest.group(1), r"^sha256:[0-9a-f]{64}$")
                self.assertNotRegex(source, r"(?m)^\s*tag\s*:")
                if path.name != "base-service-values.yaml":
                    self.assertIn(
                        f"{ACCOUNT_ID}.dkr.ecr.us-east-1.amazonaws.com/sumak/qa/", source
                    )
        self.assertIn("example.invalid", (CONFIG / "base-service-values.yaml").read_text(
            encoding="utf-8"
        ))
        platform = (ROOT / "scripts/qa/deploy_qa_platform.sh").read_text(encoding="utf-8")
        self.assertIn("kafka.yaml", platform)
        self.assertIn("keycloak.yaml", platform)
        self.assertIn(f"registry={ACCOUNT_ID}.dkr.ecr.us-east-1.amazonaws.com/sumak/qa", platform)
        self.assertRegex(platform, r"KAFKA_IMAGE.*kafka@\$kafka_digest")
        self.assertRegex(platform, r"KEYCLOAK_IMAGE.*keycloak@\$keycloak_digest")
        self.assertRegex(platform, r"RABBITMQ_IMAGE.*rabbitmq@\$rabbitmq_digest")
        for value_name in ("base-service-values.yaml", "identity-svc-values.yaml",
                           "config-svc-values.yaml"):
            self.assertTrue((CONFIG / value_name).is_file())
        self.assertTrue((ROOT / "infra/k8s/qa/sumak-qa-realm.json").is_file())


if __name__ == "__main__":
    unittest.main()
