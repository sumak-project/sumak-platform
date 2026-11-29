#!/usr/bin/env python3
"""Bounded, dependency-free unittest for the QA promotion validator."""

from __future__ import annotations

import importlib.util
import inspect
import unittest
from copy import deepcopy
from pathlib import Path
from typing import Any


REPO_ROOT = Path(__file__).resolve().parents[1]
VALIDATOR_PATH = REPO_ROOT / "config" / "quality-gates" / "validate_promotion.py"

spec = importlib.util.spec_from_file_location("validate_promotion", VALIDATOR_PATH)
assert spec is not None and spec.loader is not None
validate_promotion = importlib.util.module_from_spec(spec)
spec.loader.exec_module(validate_promotion)

validate = validate_promotion.validate
MANDATORY_GATES = validate_promotion.MANDATORY_GATES
BLOCKING_STATUSES = (
    "NOT_RUN",
    "FAIL",
    "PENDING",
    "SKIPPED",
    "CANCELLED",
    "BLOCKED_PERMISSIONS",
    "BLOCKED_CAPACITY",
    "BLOCKED_CONTRACT",
    "WAIVED_WITH_ADR",
)


def valid_evidence() -> dict[str, Any]:
    gates = [
        {
            "id": gate_id,
            "status": "PASS",
            "command": f"run-{gate_id}",
            "observed_result": "ok",
            "evidence": [f"evidence://{gate_id}"],
        }
        for gate_id in sorted(MANDATORY_GATES)
    ]
    return {
        "version": 1,
        "promotion": "DEV_TO_QA",
        "commit": "a" * 40,
        "artifact_digest": "sha256:" + "a" * 64,
        "environment_account": "account-x",
        "db_schema_version": "v1",
        "contract_version": "v1",
        "synthetic_dataset": "ds-v1",
        "executed_at": "2026-11-23T00:00:00Z",
        "reviewer": "reviewer-1",
        "manual_approval": {
            "decision": "APPROVED",
            "approved_by": "qa-approver-1",
            "approved_at": "2026-11-23T01:02:03Z",
            "evidence": "approval://qa/SCRUM-49",
        },
        "gates": gates,
    }


class ValidatePromotionTests(unittest.TestCase):
    def test_all_pass_evidence_is_valid(self):
        self.assertEqual(validate(valid_evidence()), [])

    def test_deferred_manual_approval_allows_complete_pass_gates_only(self):
        document = valid_evidence()
        document.pop("manual_approval")
        self.assertEqual(validate(document, require_manual_approval=False), [])

        for mutate in (
            lambda doc: doc.__setitem__(
                "gates", [gate for gate in doc["gates"] if gate["id"] != "unit"]
            ),
            lambda doc: doc["gates"][0].__setitem__("status", "NOT_RUN"),
            lambda doc: doc["gates"][0].__setitem__("status", "FAIL"),
            lambda doc: doc["gates"][0].__setitem__("status", "SKIPPED"),
            lambda doc: doc["gates"][0].__setitem__("status", "CANCELLED"),
        ):
            invalid = valid_evidence()
            invalid.pop("manual_approval")
            mutate(invalid)
            with self.subTest(gates=invalid["gates"]):
                self.assertTrue(
                    validate(invalid, require_manual_approval=False),
                    "defer-approval mode must still block incomplete or non-PASS gates",
                )

    def test_default_validation_still_requires_approved_manual_evidence(self):
        document = valid_evidence()
        document.pop("manual_approval")
        errors = validate(document)
        self.assertIn("'manual_approval' must be an object", errors)

    def test_expected_commit_and_digest_must_match_exactly(self):
        document = valid_evidence()
        expected_commit = document["commit"]
        expected_digest = document["artifact_digest"]
        self.assertEqual(
            validate(document, expected_commit=expected_commit, expected_digest=expected_digest),
            [],
        )

        mismatched_commit = valid_evidence()
        mismatched_commit["commit"] = "b" * 40
        commit_errors = validate(
            mismatched_commit,
            expected_commit=expected_commit,
            expected_digest=expected_digest,
        )
        self.assertTrue(
            any("commit" in error.lower() and "expected" in error.lower() for error in commit_errors),
            f"expected actionable commit binding error, received: {commit_errors}",
        )

        mismatched_digest = valid_evidence()
        mismatched_digest["artifact_digest"] = "sha256:" + "b" * 64
        digest_errors = validate(
            mismatched_digest,
            expected_commit=expected_commit,
            expected_digest=expected_digest,
        )
        self.assertTrue(
            any("digest" in error.lower() and "expected" in error.lower() for error in digest_errors),
            f"expected actionable digest binding error, received: {digest_errors}",
        )

    def test_expected_service_digests_are_bound_exactly_and_fail_closed(self):
        self.assertIn(
            "expected_digests",
            inspect.signature(validate).parameters,
            "validator must accept the complete expected service-digest set",
        )
        document = valid_evidence()
        expected = {
            "identity-svc": "sha256:" + "b" * 64,
            "config-svc": "sha256:" + "c" * 64,
        }
        document["artifact_digests"] = dict(expected)

        self.assertEqual(
            validate(document, expected_digests=expected),
            [],
        )

        for invalid in (
            {**expected, "config-svc": "sha256:" + "d" * 64},
            {"identity-svc": expected["identity-svc"]},
            {**expected, "unexpected-svc": "sha256:" + "e" * 64},
        ):
            with self.subTest(digests=invalid):
                candidate = deepcopy(document)
                candidate["artifact_digests"] = invalid
                self.assertTrue(
                    validate(candidate, expected_digests=expected),
                    "promotion must reject missing, extra, or mismatched service digests",
                )

    def test_malformed_service_digest_cannot_be_accepted(self):
        self.assertIn(
            "expected_digests",
            inspect.signature(validate).parameters,
            "validator must validate service-digest evidence",
        )
        document = valid_evidence()
        document["artifact_digests"] = {
            "identity-svc": "sha256:" + "b" * 63,
            "config-svc": "sha256:" + "c" * 64,
        }
        errors = validate(
            document,
            expected_digests={
                "identity-svc": "sha256:" + "b" * 63,
                "config-svc": "sha256:" + "c" * 64,
            },
        )
        self.assertTrue(errors, "invalid OCI digest syntax must block promotion")

    def test_missing_or_invalid_manual_approval_is_rejected(self):
        cases = (
            ("missing object", None, "'manual_approval' must be an object"),
            ("missing decision", {"approved_by": "person", "approved_at": "2026-11-23T01:02:03Z", "evidence": "approval://1"}, "'manual_approval.decision' must be 'APPROVED'"),
            ("rejected decision", {"decision": "REJECTED", "approved_by": "person", "approved_at": "2026-11-23T01:02:03Z", "evidence": "approval://1"}, "'manual_approval.decision' must be 'APPROVED'"),
            ("blank approver", {"decision": "APPROVED", "approved_by": " ", "approved_at": "2026-11-23T01:02:03Z", "evidence": "approval://1"}, "'manual_approval.approved_by' must be a non-empty string"),
            ("blank timestamp", {"decision": "APPROVED", "approved_by": "person", "approved_at": "", "evidence": "approval://1"}, "'manual_approval.approved_at' must be a non-empty string"),
            ("blank evidence", {"decision": "APPROVED", "approved_by": "person", "approved_at": "2026-11-23T01:02:03Z", "evidence": " "}, "'manual_approval.evidence' must be a non-empty string"),
        )
        for name, approval, expected in cases:
            with self.subTest(name=name):
                doc = valid_evidence()
                if approval is None:
                    doc.pop("manual_approval")
                else:
                    doc["manual_approval"] = approval
                self.assertIn(expected, validate(doc))

    def test_invalid_manual_approval_timestamp_is_rejected(self):
        for timestamp in (
            "2026-11-23T01:02:03+00:00",
            "2026-11-23T01:02Z",
            "2026-02-30T01:02:03Z",
            "2026-11-23T01:02:03z",
        ):
            with self.subTest(timestamp=timestamp):
                doc = valid_evidence()
                doc["manual_approval"]["approved_at"] = timestamp
                self.assertIn(
                    "'manual_approval.approved_at' must be an ISO 8601 UTC timestamp",
                    validate(doc),
                )

    def test_mandatory_gate_waiver_blocks_promotion_even_when_documented(self):
        doc = valid_evidence()
        gate = doc["gates"][0]
        gate["status"] = "WAIVED_WITH_ADR"
        for field in ("command", "observed_result", "evidence"):
            gate.pop(field, None)
        gate["waiver"] = {
            "adr": "adr-123",
            "reason": "capacity",
            "approved_by": "reviewer-1",
            "approved_at": "2026-11-01T00:00:00Z",
        }
        self.assertTrue(any("blocking status 'WAIVED_WITH_ADR'" in error for error in validate(doc)))

    def test_each_blocking_status_is_rejected(self):
        for status in BLOCKING_STATUSES:
            with self.subTest(status=status):
                doc = valid_evidence()
                for gate in doc["gates"]:
                    gate["status"] = status
                    for field in ("command", "observed_result", "evidence"):
                        gate.pop(field, None)
                errors = validate(doc)
                for gate_id in MANDATORY_GATES:
                    self.assertTrue(
                        any(
                            f"mandatory gate '{gate_id}' has blocking status '{status}'"
                            in error
                            for error in errors
                        ),
                        (status, gate_id, errors),
                    )

    def test_missing_gate_is_rejected(self):
        doc = valid_evidence()
        doc["gates"] = [gate for gate in doc["gates"] if gate["id"] != "unit"]
        self.assertIn("missing mandatory gates: unit", validate(doc))

    def test_duplicate_gate_is_rejected(self):
        doc = valid_evidence()
        unit = next(gate for gate in doc["gates"] if gate["id"] == "unit")
        doc["gates"].append(deepcopy(unit))
        self.assertIn("mandatory gate 'unit' is duplicated", validate(doc))

    def test_unsupported_status_is_rejected(self):
        doc = valid_evidence()
        doc["gates"][0]["status"] = "EXCUSED"
        self.assertIn("gates[0].status is not allowed", validate(doc))

    def test_incomplete_pass_evidence_is_rejected(self):
        doc = valid_evidence()
        gate = doc["gates"][0]
        gate["command"] = ""
        gate.pop("observed_result")
        gate["evidence"] = []
        errors = validate(doc)
        self.assertIn("gates[0].command is required for PASS", errors)
        self.assertIn("gates[0].observed_result is required for PASS", errors)
        self.assertIn(
            "gates[0].evidence must contain at least one evidence reference", errors
        )

    def test_incomplete_waiver_is_rejected(self):
        doc = valid_evidence()
        gate = doc["gates"][0]
        gate["status"] = "WAIVED_WITH_ADR"
        gate["waiver"] = {"adr": "adr-123"}
        errors = validate(doc)
        for field in ("reason", "approved_by", "approved_at"):
            self.assertIn(f"gates[0].waiver.{field} is required", errors)

    def test_invalid_digest_is_rejected(self):
        for bad_digest in ("not-a-digest", "sha256:" + "a" * 63):
            with self.subTest(digest=bad_digest):
                doc = valid_evidence()
                doc["artifact_digest"] = bad_digest
                self.assertIn(
                    "'artifact_digest' must be a lowercase sha256 digest",
                    validate(doc),
                )

    def test_commit_must_be_full_immutable_sha(self):
        for sha in ("abc123", "g" * 40, "a" * 64, " " + "a" * 40):
            with self.subTest(sha=sha):
                doc = valid_evidence()
                doc["commit"] = sha
                self.assertTrue(validate(doc), "invalid commit SHA must block")

    def test_execution_timestamp_must_be_valid_utc(self):
        for timestamp in ("2026-11-23T00:00:00+00:00", "2026-02-30T00:00:00Z", "2026-11-23"):
            with self.subTest(timestamp=timestamp):
                doc = valid_evidence()
                doc["executed_at"] = timestamp
                self.assertTrue(validate(doc), "invalid execution timestamp must block")

    def test_unknown_status_blocks(self):
        doc = valid_evidence()
        doc["gates"][0]["status"] = "EXCUSED"
        self.assertTrue(validate(doc))

    def test_repository_policy_matches_canonical_fail_closed_contract(self):
        policy_path = REPO_ROOT / "config" / "quality-gates" / "gate-policy.json"
        import json

        policy = json.loads(policy_path.read_text(encoding="utf-8"))
        expected_gates = {
            "unit", "architecture", "integration", "contract", "security", "load_stress"
        }
        self.assertEqual(set(policy["mandatory_gates"]), expected_gates)
        self.assertEqual(len(policy["mandatory_gates"]), len(expected_gates))
        self.assertEqual(policy["required_status"], "PASS")
        self.assertEqual(
            set(policy["blocking_statuses"]),
            {
                "NOT_RUN", "FAIL", "PENDING", "SKIPPED", "CANCELLED",
                "BLOCKED_PERMISSIONS", "BLOCKED_CAPACITY", "BLOCKED_CONTRACT",
                "WAIVED_WITH_ADR",
            },
        )
        self.assertEqual(
            set(policy["pass_evidence_fields"]),
            {"command", "observed_result", "evidence"},
        )
        self.assertEqual(validate_promotion.validate_policy(policy), [])

    def test_policy_validator_rejects_missing_or_duplicate_canonical_gates(self):
        import json

        policy = json.loads(
            (REPO_ROOT / "config" / "quality-gates" / "gate-policy.json").read_text()
        )
        for gates in (
            policy["mandatory_gates"][:-1],
            policy["mandatory_gates"] + [policy["mandatory_gates"][0]],
        ):
            with self.subTest(gates=gates):
                invalid = deepcopy(policy)
                invalid["mandatory_gates"] = gates
                self.assertTrue(validate_promotion.validate_policy(invalid))


if __name__ == "__main__":
    unittest.main()
