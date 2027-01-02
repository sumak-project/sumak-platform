#!/usr/bin/env python3
"""Static guards for the optional ALB certificate (SCRUM-286)."""
from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULE = ROOT / "infra/modules/alb"
ROOTS = ("sumak-dev/us-east-1/dev", "sumak-qa/us-east-1/qa", "sumak-prod-core/us-east-1/prod")


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class AlbSelfSignedCertificateTests(unittest.TestCase):
    def test_module_certificate_is_optional_with_count_fallback(self):
        variables, certificate = read(MODULE / "variables.tf"), read(MODULE / "certificate.tf")
        block = variables[variables.index('variable "certificate_arn"'):]
        self.assertRegex(block.split("\n}\n")[0], r"default\s*=\s*null")
        for kind in ("tls_private_key", "tls_self_signed_cert", "aws_acm_certificate"):
            res = re.search(r'resource\s+"%s"\s+"self_signed"\s*\{(.*?)\n\}\n' % kind, certificate, re.S)
            self.assertIsNotNone(res, kind)
            self.assertIn("count = local.generate_certificate", res.group(1))
        self.assertIn("generate_certificate     = local.use_supplied_certificate ? 0 : 1", certificate)
        self.assertIn("create_before_destroy = true", certificate)
        self.assertIn("listener_certificate_arn", read(MODULE / "main.tf"))
        self.assertNotIn("certificate_arn   = var.certificate_arn", read(MODULE / "main.tf"))

    def test_additional_dns_names_extend_the_san_and_keep_the_name_first(self):
        variables, certificate = read(MODULE / "variables.tf"), read(MODULE / "certificate.tf")
        block = variables[variables.index('variable "additional_dns_names"'):].split("\n}\n")[0]
        self.assertRegex(block, r"default\s*=\s*\[\]")
        self.assertIn("length(var.additional_dns_names) <= 5", block)
        self.assertIn('dns_names             = distinct(concat(["${var.name}.sumak.test"], var.additional_dns_names))', certificate)
        self.assertIn('common_name  = "${var.name}.sumak.test"', certificate)
        qa = ROOT / "infra/accounts/sumak-qa/us-east-1/qa/alb"
        self.assertIn("additional_dns_names    = var.additional_dns_names", read(qa / "main.tf"))
        self.assertIn('variable "additional_dns_names"', read(qa / "variables.tf"))

    def test_module_outputs_source_and_never_key_material(self):
        outputs = read(MODULE / "outputs.tf")
        self.assertIn('output "certificate_source"', outputs)
        self.assertNotIn("private_key", outputs)

    def test_roots_default_the_variable_and_lock_tls(self):
        for rel in ROOTS:
            with self.subTest(root=rel):
                root = ROOT / "infra/accounts" / rel / "alb"
                block = read(root / "variables.tf").split('variable "operator_ingress_cidrs"')[0]
                self.assertRegex(block, r'default\s*=\s*""')
                self.assertIn('source  = "hashicorp/tls"', read(root / "versions.tf"))
                self.assertIn('provider "registry.terraform.io/hashicorp/tls"', read(root / ".terraform.lock.hcl"))
                self.assertIn("self-signed", read(root / "README.md"))
        self.assertIn('source  = "hashicorp/tls"', read(MODULE / "versions.tf"))


if __name__ == "__main__":
    unittest.main()
