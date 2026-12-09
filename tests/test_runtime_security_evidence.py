#!/usr/bin/env python3
"""Focused contract tests for the SCRUM-146 runtime-security evidence producer.

Minimal production interface:
    produce_runtime_security_evidence(source_sha, components) -> dict

The producer must validate execution claims and derive the overall status. It
must never accept a caller-supplied aggregate PASS or treat static scanning as
runtime-security evidence.
"""

from __future__ import annotations

import importlib.util
import unittest
from copy import deepcopy
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
PRODUCER = ROOT / "scripts/ci/produce_runtime_security_evidence.py"

spec = importlib.util.spec_from_file_location("runtime_security_evidence", PRODUCER)
assert spec is not None and spec.loader is not None
runtime_security_evidence = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runtime_security_evidence)

produce_runtime_security_evidence = (
    runtime_security_evidence.produce_runtime_security_evidence
)

COMMIT = "a" * 40
REQUIRED_COMPONENTS = (
    "local_identity_authorization_oidc",
    "live_oidc_federation",
    "deployed_abac_endpoint",
    "dast",
)
NON_PASSING_STATUSES = (
    "NOT_RUN",
    "BLOCKED",
    "FAIL",
    "SKIPPED",
    "CANCELLED",
)


def passing_components() -> dict[str, dict[str, Any]]:
    return {
        "local_identity_authorization_oidc": {
            "evidence_type": "RUNTIME",
            "executed": True,
            "status": "PASS",
            "command": "./gradlew :services:identity-svc:test --tests '*Authorization*' --tests '*Oidc*'",
            "target_scope": "identity-svc local authorization and OIDC behavior",
            "observed_result": "Authorization denials and OIDC validation scenarios passed.",
            "evidence": "artifact://runtime-security/local-identity.log",
        },
        "live_oidc_federation": {
            "evidence_type": "RUNTIME",
            "executed": True,
            "status": "PASS",
            "command": "python3 scripts/security/test_live_oidc.py --environment dev",
            "target_scope": "live DEV OIDC issuer, audience, and federation exchange",
            "observed_result": "Live synthetic federation exchange succeeded.",
            "evidence": "artifact://runtime-security/live-oidc.json",
        },
        "deployed_abac_endpoint": {
            "evidence_type": "RUNTIME",
            "executed": True,
            "status": "PASS",
            "command": "python3 scripts/security/test_deployed_abac.py --environment dev",
            "target_scope": "deployed DEV ABAC-protected endpoint",
            "observed_result": "Synthetic unauthorized subject was denied and authorized subject succeeded.",
            "evidence": "artifact://runtime-security/deployed-abac.json",
        },
        "dast": {
            "evidence_type": "RUNTIME",
            "executed": True,
            "status": "PASS",
            "command": "zap-baseline.py -t https://synthetic.dev.example.invalid",
            "target_scope": "deployed DEV synthetic HTTP attack surface",
            "observed_result": "DAST completed with no policy-blocking findings.",
            "evidence": "artifact://runtime-security/dast.json",
        },
    }


class RuntimeSecurityEvidenceTests(unittest.TestCase):
    def test_all_executed_runtime_components_produce_sha_bound_pass(self):
        document = produce_runtime_security_evidence(COMMIT, passing_components())

        self.assertEqual(document["source_sha"], COMMIT)
        self.assertEqual(document["status"], "PASS")
        self.assertEqual(set(document["components"]), set(REQUIRED_COMPONENTS))
        for component_id in REQUIRED_COMPONENTS:
            component = document["components"][component_id]
            self.assertEqual(component["evidence_type"], "RUNTIME")
            self.assertIs(component["executed"], True)
            self.assertEqual(component["status"], "PASS")
            for field in ("command", "target_scope", "observed_result", "evidence"):
                self.assertIsInstance(component[field], str)
                self.assertTrue(component[field].strip(), (component_id, field))

    def test_missing_required_component_fails_closed(self):
        for missing in REQUIRED_COMPONENTS:
            with self.subTest(missing=missing):
                components = passing_components()
                components.pop(missing)
                document = produce_runtime_security_evidence(COMMIT, components)
                self.assertNotEqual(document["status"], "PASS")

    def test_non_success_or_unexecuted_component_cannot_yield_pass(self):
        for status in NON_PASSING_STATUSES:
            with self.subTest(status=status):
                components = passing_components()
                components["dast"]["status"] = status
                document = produce_runtime_security_evidence(COMMIT, components)
                self.assertNotEqual(document["status"], "PASS")

        components = passing_components()
        components["live_oidc_federation"]["executed"] = False
        self.assertNotEqual(
            produce_runtime_security_evidence(COMMIT, components)["status"],
            "PASS",
        )

    def test_executed_component_failure_reports_a_failed_gate(self):
        components = passing_components()
        components["dast"]["status"] = "FAIL"
        self.assertEqual(
            produce_runtime_security_evidence(COMMIT, components)["status"], "FAIL"
        )

    def test_missing_execution_metadata_fails_closed(self):
        for field in ("command", "target_scope", "observed_result", "evidence"):
            with self.subTest(field=field):
                components = passing_components()
                components["deployed_abac_endpoint"][field] = " "
                document = produce_runtime_security_evidence(COMMIT, components)
                self.assertNotEqual(document["status"], "PASS")

    def test_commit_must_be_the_exact_full_lowercase_sha(self):
        for invalid in ("abc123", "A" * 40, "g" * 40, "a" * 39, COMMIT + "0"):
            with self.subTest(source_sha=invalid):
                with self.assertRaises((TypeError, ValueError)):
                    produce_runtime_security_evidence(invalid, passing_components())

        document = produce_runtime_security_evidence(COMMIT, passing_components())
        self.assertEqual(document["source_sha"], COMMIT)

    def test_trivy_or_other_static_scan_is_rejected_as_runtime_evidence(self):
        static_claims = (
            {
                "evidence_type": "STATIC_SCAN",
                "command": "trivy fs --severity HIGH,CRITICAL .",
            },
            {
                "evidence_type": "RUNTIME",
                "command": "trivy image example.invalid/identity@sha256:" + "b" * 64,
            },
        )
        for claim in static_claims:
            with self.subTest(claim=claim):
                components = passing_components()
                components["dast"].update(claim)
                document = produce_runtime_security_evidence(COMMIT, components)
                self.assertNotEqual(document["status"], "PASS")
                self.assertNotEqual(
                    document["components"]["dast"]["status"],
                    "PASS",
                )

    def test_input_claims_are_not_mutated_or_allowed_to_supply_overall_pass(self):
        components = passing_components()
        components["overall_status"] = {"status": "PASS"}
        components["dast"]["status"] = "NOT_RUN"
        original = deepcopy(components)

        document = produce_runtime_security_evidence(COMMIT, components)

        self.assertNotEqual(document["status"], "PASS")
        self.assertEqual(components, original)


if __name__ == "__main__":
    unittest.main()
