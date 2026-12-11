#!/usr/bin/env python3
"""Fail-closed static guardrails for the public entry module and its roots."""

from __future__ import annotations

import ipaddress
import re
import unittest
from pathlib import Path

import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "infra/accounts"))
from sync_accounts import load_accounts  # noqa: E402


REPO_ROOT = Path(__file__).resolve().parents[1]
MODULE = REPO_ROOT / "infra/modules/alb"
# environment -> (account directory, profile, account ID, gateway NodePort)
ENVIRONMENTS = {
    "dev": ("sumak-dev", "sumak-dev", "183172833766", 30443),
    "qa": ("sumak-qa", "sumak-qa", load_accounts()["sumak-qa"], 30444),
    "prod": ("sumak-prod-core", "sumak-prod-core", "369879349549", 30445),
}
# https://www.cloudflare.com/ips-v4
CLOUDFLARE_IPV4 = {
    "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22",
    "141.101.64.0/18", "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20",
    "197.234.240.0/22", "198.41.128.0/17", "162.158.0.0/15", "104.16.0.0/13",
    "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
}


def blocks(source: str, kind: str) -> list[str]:
    marker = re.compile(rf'{kind}\s+"[^"]+"(?:\s+"[^"]+")?\s*\{{')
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


def terraform(directory: Path) -> str:
    return "\n".join(
        path.read_text(encoding="utf-8") for path in sorted(directory.glob("*.tf"))
    )


def root_of(env: str) -> Path:
    return REPO_ROOT / f"infra/accounts/{ENVIRONMENTS[env][0]}/us-east-1/{env}/alb"


class EntryAlbBoundaryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.module = terraform(MODULE)
        cls.roots = {env: terraform(root_of(env)) for env in ENVIRONMENTS}

    def resource(self, kind: str, name: str) -> str:
        found = blocks(self.module, rf'resource\s+"{kind}"')
        matches = [b for b in found if re.match(rf'resource\s+"{kind}"\s+"{name}"', b)]
        self.assertEqual(len(matches), 1, f"{kind}.{name}")
        return matches[0]

    def test_roots_are_pinned_to_their_account_and_locked_s3_backend(self):
        for env, (_, profile, account, _) in ENVIRONMENTS.items():
            with self.subTest(env=env):
                source = self.roots[env]
                self.assertIn(f'allowed_account_ids = ["{account}"]', source)
                self.assertRegex(source, rf'(?m)^\s*Environment\s*=\s*"{env}"')
                backend = blocks(source, r'backend')[0]
                self.assertIn(f"sumak-{env}-tfstate-{account}-us-east-1", backend)
                self.assertIn(f"us-east-1/{env}/alb/terraform.tfstate", backend)
                self.assertRegex(backend, r"use_lockfile\s*=\s*true")
                self.assertEqual(set(re.findall(r'profile\s*=\s*"([^"]+)"', source)), {profile})
                for other, (_, _, other_account, _) in ENVIRONMENTS.items():
                    # DEV is local-only and may share an account with QA (SCRUM-242).
                    if other != env and other_account != account:
                        self.assertNotIn(other_account, source)
                self.assertTrue((root_of(env) / ".terraform.lock.hcl").is_file())

    def test_roots_target_their_own_nodes_on_the_gateway_node_port(self):
        for env, (*_, port) in ENVIRONMENTS.items():
            with self.subTest(env=env):
                modules = blocks(self.roots[env], r'module')
                self.assertEqual(len(modules), 1)
                call = modules[0]
                self.assertIn("../../../../../modules/alb", call)
                self.assertRegex(call, rf"(?m)^\s*node_port\s*=\s*{port}$")
                self.assertIn('network_subnet_ids_by_tier["public"]', call)
                self.assertIn("cluster_security_group_id", call)
                self.assertIn("autoscaling_groups[0].name", call)
                self.assertIn(f'name = "sumak-{env}"', self.roots[env])
                values = REPO_ROOT / f"config/{env}/api-gateway-values.yaml"
                if values.is_file():
                    source = values.read_text(encoding="utf-8")
                    self.assertRegex(source, rf"(?m)^\s+nodePort:\s*{port}\s*$")
                    self.assertRegex(source, r"(?m)^\s+path:\s*/health/ready\s*$")
                    self.assertRegex(source, r"(?m)^\s+scheme:\s*HTTPS\s*$")

    def test_certificate_and_operator_addresses_are_never_committed(self):
        for env, source in self.roots.items():
            with self.subTest(env=env):
                self.assertNotRegex(source, r"arn:aws:acm:")
                self.assertNotRegex(source, r"\d+\.\d+\.\d+\.\d+")
                operator = [b for b in blocks(source, r'variable')
                            if '"operator_ingress_cidrs"' in b]
                self.assertRegex(operator[0], r"default\s*=\s*\[\]")
        ignored = (REPO_ROOT / ".gitignore").read_text(encoding="utf-8")
        self.assertIn("**/operator.auto.tfvars", ignored)
        # SCRUM-286: the module may create only the generated self-signed pair; roots never.
        roots = "".join(self.roots.values())
        self.assertNotRegex(roots, r'resource\s+"(?:aws_acm_certificate|tls_private_key)')
        self.assertNotIn("private_key", roots)
        for kind in ("aws_acm_certificate", "tls_private_key"):
            for name in re.findall(r'resource\s+"%s"\s+"(\w+)"' % kind, self.module):
                self.assertEqual(name, "self_signed")
        self.assertNotIn("private_key", (MODULE / "outputs.tf").read_text(encoding="utf-8"))

    def test_single_public_alb_with_single_tls13_https_listener(self):
        lbs = blocks(self.module, r'resource\s+"aws_lb"')
        self.assertEqual(len(lbs), 1)
        self.assertRegex(lbs[0], r"(?m)^\s*internal\s*=\s*false")
        self.assertRegex(lbs[0], r'(?m)^\s*load_balancer_type\s*=\s*"application"')
        self.assertRegex(lbs[0], r"(?m)^\s*security_groups\s*=\s*\[aws_security_group\.alb\.id\]")
        self.assertRegex(lbs[0], r"(?m)^\s*drop_invalid_header_fields\s*=\s*true")
        self.assertRegex(lbs[0], r"(?m)^\s*enable_deletion_protection\s*=\s*true")
        listeners = blocks((MODULE / "main.tf").read_text(encoding="utf-8"),
                           r'resource\s+"aws_lb_listener"')
        self.assertEqual(len(listeners), 1)
        self.assertRegex(listeners[0], r"(?m)^\s*port\s*=\s*443$")
        self.assertRegex(listeners[0], r'(?m)^\s*protocol\s*=\s*"HTTPS"')
        self.assertIn("ELBSecurityPolicy-TLS13-1-2-2021-06", listeners[0])
        self.assertIn("aws_wafv2_web_acl_association.this", listeners[0])

    def test_targets_are_node_instances_over_https_with_readiness_check(self):
        target = self.resource("aws_lb_target_group", "gateway")
        self.assertRegex(target, r'(?m)^\s*target_type\s*=\s*"instance"')
        self.assertEqual(len(re.findall(r'(?m)^\s*protocol\s*=\s*"HTTPS"', target)), 2)
        self.assertRegex(target, r"(?m)^\s*path\s*=\s*var\.health_check_path")
        self.assertRegex(
            self.module, r'(?s)variable\s+"health_check_path"\s*\{[^}]*default\s*=\s*"/health/ready"'
        )
        attachment = self.resource("aws_autoscaling_attachment", "nodes")
        self.assertIn("var.autoscaling_group_name", attachment)

    def test_ingress_is_limited_to_cloudflare_and_operator_ranges(self):
        pinned = re.findall(r'"(\d+\.\d+\.\d+\.\d+/\d+)"',
                            (MODULE / "cloudflare.tf").read_text(encoding="utf-8"))
        self.assertEqual(set(pinned), CLOUDFLARE_IPV4)
        self.assertEqual(len(pinned), len(CLOUDFLARE_IPV4))
        self.assertTrue(all(ipaddress.ip_network(c).prefixlen >= 13 for c in pinned))
        restricted = "".join(p.read_text(encoding="utf-8")
                             for p in MODULE.glob("*.tf") if p.name != "public.tf")
        self.assertNotIn("0.0.0.0/0", restricted)
        self.assertNotIn("::/0", self.module)
        self.assertNotRegex(self.module, r"(?m)^\s*(?:ingress|egress)\s*\{")
        cidr_rules = [r for r in blocks(restricted, r'resource\s+"aws_vpc_security_group_ingress_rule"')
                      if re.search(r"(?m)^\s*cidr_ipv[46]\s*=", r)]
        self.assertEqual(len(cidr_rules), 2)
        for rule in cidr_rules:
            self.assertIn("aws_security_group.alb.id", rule)
            self.assertRegex(rule, r"(?m)^\s*from_port\s*=\s*443$")
            self.assertRegex(rule, r"(?m)^\s*to_port\s*=\s*443$")
        sources = {re.search(r"for_each\s*=\s*(.+)", r).group(1) for r in cidr_rules}
        self.assertEqual(sources, {"toset(local.cloudflare_ipv4_cidrs)", "var.operator_ingress_cidrs"})
        operator = [b for b in blocks(self.module, r'variable') if '"operator_ingress_cidrs"' in b][0]
        self.assertRegex(operator, r"default\s*=\s*\[\]")
        self.assertIn(">= 24", operator)

    def test_public_ingress_is_opt_in_redirect_only_on_http_and_qa_only(self):
        variable = [b for b in blocks(self.module, r'variable') if '"public_ingress"' in b][0]
        self.assertRegex(variable, r"default\s*=\s*false")
        public = (MODULE / "public.tf").read_text(encoding="utf-8")
        resources = blocks(public, r'resource')
        self.assertEqual(len(resources), 3)
        for item in resources:
            self.assertRegex(item, r"count\s*=\s*var\.public_ingress \? 1 : 0")
        rules = blocks(public, r'resource\s+"aws_vpc_security_group_ingress_rule"')
        self.assertEqual({re.search(r"from_port\s*=\s*(\d+)", r).group(1) for r in rules},
                         {"80", "443"})
        listener = blocks(public, r'resource\s+"aws_lb_listener"')[0]
        self.assertRegex(listener, r'type\s*=\s*"redirect"')
        self.assertNotIn("forward", listener)
        self.assertIn("aws_wafv2_web_acl_association.this", listener)
        self.assertEqual(
            {env for env, source in self.roots.items()
             if re.search(r"(?m)^\s*public_ingress\s*=\s*true", source)}, {"qa"})

    def test_alb_and_nodes_talk_only_on_the_node_port(self):
        egress = blocks(self.module, r'resource\s+"aws_vpc_security_group_egress_rule"')
        self.assertEqual(len(egress), 1)
        self.assertIn("security_group_id            = aws_security_group.alb.id", egress[0])
        self.assertIn("referenced_security_group_id = var.node_security_group_id", egress[0])
        nodes = self.resource("aws_vpc_security_group_ingress_rule", "nodes_from_alb")
        self.assertIn("referenced_security_group_id = aws_security_group.alb.id", nodes)
        for rule in (egress[0], nodes):
            self.assertRegex(rule, r"(?m)^\s*from_port\s*=\s*var\.node_port$")
            self.assertRegex(rule, r"(?m)^\s*to_port\s*=\s*var\.node_port$")

    def test_web_acl_blocks_managed_rules_and_rate_limits_without_trusting_spoofed_ip(self):
        acl = self.resource("aws_wafv2_web_acl", "this")
        for group in ("AWSManagedRulesCommonRuleSet", "AWSManagedRulesKnownBadInputsRuleSet"):
            self.assertIn(group, self.module)
        self.assertNotIn("rule_action_override", self.module)
        self.assertNotRegex(self.module, r"count\s*\{\}")
        self.assertRegex(acl, r"override_action\s*\{\s*none\s*\{\}")
        rates = {name: rule for rule in re.split(r"(?m)^  rule \{", acl)
                 for name in re.findall(r'name\s*=\s*"(rate-limit-[a-z-]+)"', rule)}
        self.assertEqual(set(rates), {"rate-limit-cloudflare-client", "rate-limit-direct-client"})
        cloudflare = rates["rate-limit-cloudflare-client"]
        self.assertIn('"CF-Connecting-IP"', cloudflare)
        self.assertIn("aws_wafv2_ip_set.cloudflare.arn", cloudflare)
        self.assertNotIn("not_statement", cloudflare)
        direct = rates["rate-limit-direct-client"]
        self.assertRegex(direct, r'aggregate_key_type\s*=\s*"IP"')
        self.assertNotIn("forwarded_ip_config", direct)
        self.assertIn("not_statement", direct)
        for rule in rates.values():
            self.assertRegex(rule, r"action\s*\{\s*block\s*\{\}")
        self.assertNotRegex(acl, r"sampled_requests_enabled\s*=\s*true")
        self.assertNotRegex(acl, r"cloudwatch_metrics_enabled\s*=\s*false")
        association = self.resource("aws_wafv2_web_acl_association", "this")
        self.assertIn("aws_lb.this.arn", association)

    def test_origin_pull_mutual_tls_is_disabled_by_default(self):
        variable = [b for b in blocks(self.module, r'variable') if '"origin_pull_trust_store"' in b][0]
        self.assertRegex(variable, r"default\s*=\s*null")
        self.assertRegex(self.module, r'mode\s*=\s*"verify"')

    def test_forbidden_capabilities_and_unrelated_network_resources_are_absent(self):
        everything = self.module + "".join(self.roots.values())
        self.assertNotRegex(
            everything,
            r'resource\s+"(?:aws_route53_\w+|aws_route|aws_iam_\w+|aws_vpc|aws_subnet|'
            r"aws_internet_gateway|aws_nat_gateway|aws_eip|aws_vpc_peering_connection|"
            r'aws_ec2_transit_gateway|aws_vpn_connection|aws_vpn_gateway)"',
        )
        self.assertNotRegex(everything, r"(?m)^\s*alias\s*=")
        self.assertNotRegex(everything, r"(?m)^\s*assume_role\s*\{")


if __name__ == "__main__":
    unittest.main()
