#!/usr/bin/env python3
"""Produce SHA-bound, fail-closed runtime-security evidence."""

from __future__ import annotations

import argparse
import json
import re
from copy import deepcopy
from pathlib import Path
from typing import Any


REQUIRED_COMPONENTS = (
    "local_identity_authorization_oidc",
    "live_oidc_federation",
    "deployed_abac_endpoint",
    "dast",
)
COMMIT_SHA = re.compile(r"^[0-9a-f]{40}$")
STATIC_COMMAND = re.compile(r"\b(?:trivy|gitleaks|semgrep|zizmor)\b", re.IGNORECASE)
REQUIRED_FIELDS = ("command", "target_scope", "observed_result", "evidence")


def _is_non_empty_text(value: Any) -> bool:
    return isinstance(value, str) and bool(value.strip())


def _is_runtime_pass(component: Any) -> bool:
    if not isinstance(component, dict):
        return False
    if component.get("evidence_type") != "RUNTIME":
        return False
    if component.get("executed") is not True or component.get("status") != "PASS":
        return False
    if not all(_is_non_empty_text(component.get(field)) for field in REQUIRED_FIELDS):
        return False
    return STATIC_COMMAND.search(component["command"]) is None


def produce_runtime_security_evidence(
    source_sha: str,
    components: dict[str, Any],
    required_components: tuple[str, ...] = REQUIRED_COMPONENTS,
) -> dict[str, Any]:
    """Return evidence whose aggregate status is derived, never caller supplied."""
    if not isinstance(source_sha, str) or not COMMIT_SHA.fullmatch(source_sha):
        raise ValueError("source_sha must be a full lowercase 40-character Git SHA")
    if not isinstance(components, dict):
        raise TypeError("components must be an object")

    claims = deepcopy(components)
    normalized: dict[str, dict[str, Any]] = {}
    all_pass = True
    any_failed = False
    for component_id in required_components:
        claim = claims.get(component_id)
        if not isinstance(claim, dict):
            claim = {
                "evidence_type": "RUNTIME",
                "executed": False,
                "status": "NOT_RUN",
                "observed_result": "Required runtime-security evidence is missing.",
            }
        if not _is_runtime_pass(claim):
            all_pass = False
            if claim.get("status") == "PASS":
                claim["status"] = "FAIL"
                claim["observed_result"] = (
                    "Rejected runtime PASS: execution metadata is incomplete "
                    "or the command is a static scanner."
                )
            if claim.get("status") == "FAIL":
                any_failed = True
        normalized[component_id] = claim

    return {
        "version": 1,
        "gate": "security",
        "evidence_kind": "RUNTIME_SECURITY",
        "source_sha": source_sha,
        "status": "PASS" if all_pass else ("FAIL" if any_failed else "BLOCKED"),
        "components": normalized,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--components", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()

    components = json.loads(args.components.read_text(encoding="utf-8"))
    evidence = produce_runtime_security_evidence(args.source_sha, components)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    print(f"Runtime-security evidence: {evidence['status']} ({args.output})")
    return 0 if evidence["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
