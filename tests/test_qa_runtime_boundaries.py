#!/usr/bin/env python3
"""Dependency-free fail-closed static guardrails for the QA runtime."""
from __future__ import annotations

import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
ROOT = REPO / "infra/accounts/sumak-qa/us-east-1/qa"
ACCOUNT = "043043557437"
ROOTS = ("state-backend", "network", "network-boundaries", "eks", "bastion",
         "admin-access", "ecr", "ecr-platform", "postgresql")
DEV_MARKERS = ("632080579751", "772355916718", "sumak-dev", "sumak/dev",
               "rds-core-dev", "sumak-dev-tfstate", "us-east-1/dev",
               "arn:aws:iam::632080579751")


def read_tree(path: Path) -> str:
    return "\n".join(p.read_text(encoding="utf-8") for p in sorted(path.rglob("*"))
                     if p.is_file() and p.suffix != ".lock")


class QaRuntimeBoundaryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sources = {name: read_tree(ROOT / name) for name in ROOTS}

    def test_roots_lockfiles_provider_and_qa_backend(self):
        self.assertTrue(set(ROOTS).issubset({p.name for p in ROOT.iterdir()}))
        for name, source in self.sources.items():
            path = ROOT / name
            self.assertTrue(list(path.glob("*.tf")), name)
            self.assertTrue((path / "versions.tf").is_file(), name)
            self.assertTrue((path / ".terraform.lock.hcl").is_file(), name)
            self.assertIn(f'allowed_account_ids = ["{ACCOUNT}"]', source, name)
            self.assertIn('profile             = "sumak-qa"', source, name)
            self.assertIn('region              = "us-east-1"', source, name)
            self.assertRegex(source, r'Environment\s*=\s*"qa"')
            if name != "admin-access":
                tf_source = "\n".join(p.read_text() for p in path.glob("*.tf"))
                self.assertIn("../../../../../modules/", tf_source, name)
            self.assertIn('bucket       = "sumak-qa-tfstate-043043557437-us-east-1"', source)
            self.assertIn(f"key          = \"us-east-1/qa/{name}/terraform.tfstate\"", source)
            self.assertRegex(source, r"encrypt\s*=\s*true")
            self.assertRegex(source, r"use_lockfile\s*=\s*true")
        all_qa = read_tree(ROOT) + read_tree(REPO / "config/qa")
        for marker in DEV_MARKERS:
            self.assertNotIn(marker, all_qa, marker)

    def test_state_bucket_is_owned_encrypted_and_protected(self):
        source = self.sources["state-backend"]
        self.assertIn('module "state_backend"', source)
        self.assertIn("terraform-state-backend", source)
        self.assertIn("prevent_destroy", read_tree(REPO / "infra/modules/terraform-state-backend"))
        self.assertNotRegex(source, r"(?im)^\s*(?:terraform\s+)?import\s")

    def test_network_has_isolated_cidr_three_zones_and_tiers(self):
        source = "\n".join(p.read_text() for p in (ROOT / "network").glob("*.tf"))
        self.assertIn('name     = "sumak-qa"', source)
        self.assertIn('vpc_cidr = "10.20.0.0/16"', source)
        self.assertNotRegex(source, r'(?m)^\s*vpc_cidr\s*=\s*"10\.10\.0\.0/16"')
        for zone in ("us-east-1a", "us-east-1b", "us-east-1c"):
            self.assertIn(zone, source)
        for tier in ("public_cidr", "application_cidr", "data_cidr"):
            self.assertIn(tier, source)
        sg = read_tree(REPO / "infra/modules/network-security-groups")
        self.assertNotRegex(sg, r'(?m)^\s*cidr_ipv[46]\s*=\s*"(?:0\.0\.0\.0/0|::/0)"')
        self.assertIn('name_prefix                = "sumak-qa"', self.sources["network-boundaries"])
        self.assertIn("us-east-1/qa/network/terraform.tfstate", self.sources["network-boundaries"])

    def test_eks_reuses_roles_and_has_private_endpoint(self):
        source = self.sources["eks"]
        self.assertIn('name               = "sumak-qa"', source)
        self.assertIn('name               = "sumak-qa-general"', source)
        self.assertIn("LabEksClusterRole", source)
        self.assertIn("LabEksNodeRole", source)
        self.assertIn('043043557437:role/', source)
        self.assertIn("043043557437", source)
        module = read_tree(REPO / "infra/modules/eks-control-plane")
        self.assertRegex(module, r"endpoint_public_access\s*=\s*false")
        self.assertRegex(module, r"endpoint_private_access\s*=\s*true")
        self.assertNotRegex(read_tree(ROOT), r'resource\s+"aws_iam_role"|IRSA')

    def test_bastion_private_and_lab_profile(self):
        source = self.sources["bastion"]
        self.assertIn("private-ssm-bastion", source)
        self.assertIn('name                  = "sumak-qa"', source)
        self.assertIn('"LabInstanceProfile"', source)
        self.assertIn("existing_running_ec2_count", source)
        self.assertIn("existing_running_vcpu_count", source)
        module = read_tree(REPO / "infra/modules/private-ssm-bastion")
        self.assertRegex(module, r"associate_public_ip_address\s*=\s*false")
        self.assertNotRegex(module, r'from_port\s*=\s*22')

    def test_learner_lab_limits_and_reservation(self):
        source = self.sources["bastion"] + read_tree(REPO / "infra/modules/private-ssm-bastion")
        self.assertIn("existing_running_ec2_count", source)
        self.assertIn("existing_running_vcpu_count", source)
        self.assertRegex(source, r"9")
        self.assertRegex(source, r"32")
        for name in ("eks",):
            self.assertNotRegex(self.sources[name], r"spot|fleet")
        rds = self.sources["postgresql"]
        self.assertIn("db.t3.medium", rds)
        self.assertNotIn("db.t3.large", rds)

    def test_postgres_private_tls_scoped_roles_and_bootstrap(self):
        source = self.sources["postgresql"]
        self.assertIn("private-postgresql-capacity", source)
        self.assertIn('"rds-core-qa"', source)
        module = read_tree(REPO / "infra/modules/private-postgresql-capacity")
        self.assertRegex(module, r"publicly_accessible\s*=\s*false")
        self.assertRegex(module, r"storage_encrypted\s*=\s*true")
        self.assertIn("rds.force_ssl", module)
        self.assertIn("owner_security_group_ids", source)
        bootstrap = (ROOT / "postgresql/bootstrap.sql").read_text(encoding="utf-8")
        for role in ("identity_", "config_", "sumak_identity", "sumak_config"):
            self.assertIn(role, bootstrap)
        self.assertIn('name               = "rds-core-qa"', source)
        self.assertRegex(source, r"db\.t3\.(?:micro|small|medium)")
        self.assertRegex(source, r"allocated_storage\s*>=\s*20")
        self.assertRegex(source, r"allocated_storage\s*<=\s*100")

    def test_ecr_repositories_are_qa_immutable_scanned_encrypted(self):
        source = self.sources["ecr"] + self.sources["ecr-platform"]
        for repo in ("identity-svc", "config-svc", "keycloak", "kafka"):
            self.assertIn(f"sumak/qa/{repo}", source)
        module = read_tree(REPO / "infra/modules/ecr-repository")
        self.assertRegex(module, r"IMMUTABLE")
        self.assertIn("scan_on_push", module)
        self.assertIn("AES256", module)
        self.assertIn("prevent_destroy", module)
        self.assertNotIn("replication", source.lower())

    def test_admin_access_has_only_two_private_443_rules(self):
        source = self.sources["admin-access"]
        rules = re.findall(r'resource\s+"aws_vpc_security_group_(?:ingress|egress)_rule"\s+"[^"]+"\s*\{', source)
        self.assertEqual(len(rules), 2)
        self.assertEqual(source.count("from_port                    = 443"), 2)
        self.assertNotIn("0.0.0.0/0", source)
        self.assertNotIn("::/0", source)

    def test_account_map_and_qa_values(self):
        accounts = (REPO / "infra/accounts-map.yaml").read_text(encoding="utf-8")
        entry = re.search(r"(?ms)^  - name: sumak-qa\n(.*?)(?=^  - name:|\Z)", accounts)
        self.assertIsNotNone(entry)
        assert entry
        for expected in ('profile: sumak-qa', 'accountId: "043043557437"',
                         "role: LabRole", "region: us-east-1", "group: QA"):
            self.assertIn(expected, entry.group(1))
        for service in ("identity-svc", "config-svc"):
            values = (REPO / f"config/qa/{service}-values.yaml").read_text(encoding="utf-8")
            self.assertIn(f"fullnameOverride: {service}", values)
            self.assertIn(f"043043557437.dkr.ecr.us-east-1.amazonaws.com/sumak/qa/{service}", values)
            self.assertRegex(values, r"sha256:[0-9a-f]{64}")
            self.assertIn(f"existingConfigMap: {service}-env", values)
            self.assertIn(f"existingSecret: {service}-db", values)
            self.assertIn("port: 9090", values)
        self.assertFalse((ROOT / "alb").exists())


if __name__ == "__main__":
    unittest.main()
