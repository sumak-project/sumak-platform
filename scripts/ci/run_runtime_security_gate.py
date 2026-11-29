#!/usr/bin/env python3
"""Run bounded local Identity and Config security tests and emit fail-closed evidence."""

from __future__ import annotations

import argparse
import json
import shlex
import subprocess
from pathlib import Path

from produce_runtime_security_evidence import produce_runtime_security_evidence


IDENTITY_COMMAND = (
    "./gradlew :services:identity-svc:test --no-daemon "
    "--tests ec.gob.sumak.identity.security.AuthorizationDenialTest "
    "--tests ec.gob.sumak.identity.domain.OidcIdentityTest "
    "--tests ec.gob.sumak.identity.domain.RoleAssignmentTest"
)
CONFIG_COMMAND = (
    "./gradlew :services:config-svc:test --no-daemon "
    "--tests ec.gob.sumak.config.application.AuthorizeConfigAccessServiceTest "
    "--tests ec.gob.sumak.config.adapter.out.IdentityGrpcCallerAuthorityTest"
)
REQUIRED_COMPONENTS = (
    "local_identity_authorization_oidc",
    "local_config_authorization",
    "live_oidc_federation",
    "deployed_abac_endpoint",
    "dast",
)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--live-oidc-command",
                        help="Sanitized command that runs the approved live synthetic OIDC check.")
    parser.add_argument("--deployed-abac-command",
                        help="Sanitized command that runs approved deployed ABAC positive and negative calls.")
    parser.add_argument("--dast-command",
                        help="Sanitized command that runs approved deployed-endpoint DAST.")
    args = parser.parse_args()

    root = args.root.resolve()
    evidence_path = args.evidence.resolve()
    log_path = evidence_path.with_name(f"runtime-security-{args.source_sha}.log")
    evidence_path.parent.mkdir(parents=True, exist_ok=True)
    identity = subprocess.run(
        IDENTITY_COMMAND.split(), cwd=root, text=True, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, check=False,
    )
    config = subprocess.run(
        CONFIG_COMMAND.split(), cwd=root, text=True, stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, check=False,
    )
    log_path.write_text(
        f"$ {IDENTITY_COMMAND}\n{identity.stdout}\n"
        f"$ {CONFIG_COMMAND}\n{config.stdout}",
        encoding="utf-8",
    )
    def runtime_component(component_id: str, command: str | None, target_scope: str) -> dict[str, object]:
        if not command:
            return {
                "evidence_type": "RUNTIME", "executed": False, "status": "NOT_RUN",
                "command": "NOT_RUN", "target_scope": target_scope,
                "observed_result": "Required approved runtime command was not supplied.",
                "evidence": log_path.name,
            }
        completed = subprocess.run(
            shlex.split(command), cwd=root, text=True, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, check=False,
        )
        with log_path.open("a", encoding="utf-8") as log:
            log.write(f"\n$ {command}\n{completed.stdout}\n")
        return {
            "evidence_type": "RUNTIME", "executed": True,
            "status": "PASS" if completed.returncode == 0 else "FAIL",
            "command": command, "target_scope": target_scope,
            "observed_result": (
                "Approved live synthetic runtime check completed successfully."
                if completed.returncode == 0 else "Approved live synthetic runtime check failed; inspect sanitized log."
            ),
            "evidence": log_path.name, "exit_status": completed.returncode,
        }

    components = {
        "local_identity_authorization_oidc": {
            "evidence_type": "RUNTIME", "executed": True,
            "status": "PASS" if identity.returncode == 0 else "FAIL",
            "command": IDENTITY_COMMAND,
            "target_scope": "identity-svc local synthetic authorization denials, role assignment, and OIDC issuer/audience/environment isolation",
            "observed_result": "Selected local synthetic Identity security tests passed." if identity.returncode == 0 else "Selected local synthetic Identity security tests failed.",
            "evidence": log_path.name, "exit_status": identity.returncode,
        },
        "local_config_authorization": {
            "evidence_type": "RUNTIME", "executed": True,
            "status": "PASS" if config.returncode == 0 else "FAIL",
            "command": CONFIG_COMMAND,
            "target_scope": "config-svc local synthetic authorization denials and Identity gRPC caller authority",
            "observed_result": "Selected local synthetic Config security tests passed." if config.returncode == 0 else "Selected local synthetic Config security tests failed.",
            "evidence": log_path.name, "exit_status": config.returncode,
        },
        "live_oidc_federation": runtime_component(
            "live_oidc_federation", args.live_oidc_command,
            "live DEV demo Keycloak issuer, audience, and signature validation"),
        "deployed_abac_endpoint": runtime_component(
            "deployed_abac_endpoint", args.deployed_abac_command,
            "deployed DEV Config gRPC authorized access and authorization denial"),
        "dast": runtime_component(
            "dast", args.dast_command,
            "deployed DEV Identity and Config HTTP endpoints"),
    }
    evidence = produce_runtime_security_evidence(args.source_sha, components, REQUIRED_COMPONENTS)
    evidence_path.write_text(json.dumps(evidence, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"{evidence['status']}: runtime-security evidence written to {evidence_path}")
    return 0 if evidence["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
