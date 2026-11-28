#!/usr/bin/env python3
"""Run bounded local Identity security tests and emit fail-closed evidence."""

from __future__ import annotations

import argparse
import json
import subprocess
from pathlib import Path

from produce_runtime_security_evidence import produce_runtime_security_evidence


COMMAND_TEXT = (
    "./gradlew :services:identity-svc:test --no-daemon "
    "--tests ec.gob.sumak.identity.security.AuthorizationDenialTest "
    "--tests ec.gob.sumak.identity.domain.OidcIdentityTest "
    "--tests ec.gob.sumak.identity.domain.RoleAssignmentTest"
)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()

    root = args.root.resolve()
    evidence_path = args.evidence.resolve()
    log_path = evidence_path.with_name(f"runtime-security-{args.source_sha}.log")
    evidence_path.parent.mkdir(parents=True, exist_ok=True)

    completed = subprocess.run(
        COMMAND_TEXT.split(),
        cwd=root,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        check=False,
    )
    log_path.write_text(completed.stdout, encoding="utf-8")
    local_pass = completed.returncode == 0
    components = {
        "local_identity_authorization_oidc": {
            "evidence_type": "RUNTIME",
            "executed": True,
            "status": "PASS" if local_pass else "FAIL",
            "command": COMMAND_TEXT,
            "target_scope": (
                "identity-svc local synthetic authorization denials, role "
                "assignment, and OIDC issuer/audience/environment isolation"
            ),
            "observed_result": (
                "Selected local synthetic Identity security tests passed."
                if local_pass
                else "Selected local synthetic Identity security tests failed."
            ),
            "evidence": log_path.name,
            "exit_status": completed.returncode,
        },
        "live_oidc_federation": {
            "evidence_type": "RUNTIME",
            "executed": False,
            "status": "BLOCKED",
            "command": "NOT_RUN",
            "target_scope": "live DEV OIDC broker and institutional federation",
            "observed_result": "No implemented live federation target or approved credentials.",
            "evidence": "SCRUM-146",
        },
        "deployed_abac_endpoint": {
            "evidence_type": "RUNTIME",
            "executed": False,
            "status": "BLOCKED",
            "command": "NOT_RUN",
            "target_scope": "deployed DEV ABAC-protected endpoint",
            "observed_result": "No deployed runtime target is available.",
            "evidence": "SCRUM-146",
        },
        "dast": {
            "evidence_type": "RUNTIME",
            "executed": False,
            "status": "NOT_RUN",
            "command": "NOT_RUN",
            "target_scope": "deployed DEV synthetic attack surface",
            "observed_result": "No deployed DAST target is available.",
            "evidence": "SCRUM-146",
        },
    }
    evidence = produce_runtime_security_evidence(args.source_sha, components)
    evidence_path.write_text(
        json.dumps(evidence, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    print(f"{evidence['status']}: runtime-security evidence written to {evidence_path}")
    return 0 if evidence["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
