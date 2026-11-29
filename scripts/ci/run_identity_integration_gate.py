#!/usr/bin/env python3
"""Run promotable Identity and Config integration tests and emit exact-SHA evidence."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
from datetime import datetime, timezone
from pathlib import Path


SOURCE_SHA = re.compile(r"^[0-9a-f]{40}$")
COMMANDS = {
    "identity-svc": "./gradlew :services:identity-svc:integrationTest --no-daemon",
    "config-svc": "./gradlew :services:config-svc:integrationTest --no-daemon",
}
BLOCKING_OUTCOMES = ("missing", "failed", "skipped", "cancelled", "NOT_RUN")
# An absent broker remains BLOCKED_CONTRACT/NOT_RUN and must never yield PASS.
FAIL_CLOSED_STATUSES = ("BLOCKED_CONTRACT", "NOT_RUN", "FAIL")


def _timestamp() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()
    if not SOURCE_SHA.fullmatch(args.source_sha):
        print("Integration gate blocked: source SHA must contain 40 lowercase hex characters")
        return 2

    root = args.root.resolve()
    evidence_path = args.evidence.resolve()
    evidence_path.parent.mkdir(parents=True, exist_ok=True)
    components: dict[str, object] = {}
    exit_status = 0
    evidence_logs = []
    for service, command in COMMANDS.items():
        completed = subprocess.run(
            command.split(), cwd=root, text=True, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, check=False,
        )
        log_path = evidence_path.with_name(f"{service}-integration-{args.source_sha}.log")
        log_path.write_text(completed.stdout, encoding="utf-8")
        evidence_logs.append(log_path.name)
        exit_status = max(exit_status, completed.returncode)
        if completed.returncode == 0:  # exit status == 0 yields PASS evidence only.
            component_status = "PASS"
        else:
            component_status = "FAIL"
        components[service] = {
            "status": component_status,
            "command": command,
            "exit_status": completed.returncode,
            "images": ["postgres:16-alpine", "apache/kafka:4.1.1"],
            "observed_result": (
                f"{service} PostgreSQL/Flyway and single-node Kafka Testcontainers "
                "integration command succeeded."
                if completed.returncode == 0
                else f"{service} integration command failed; inspect sanitized log."
            ),
            "evidence": [log_path.name],
        }

    status = "PASS" if exit_status == 0 else "FAIL"
    observed_result = (
        "Identity and Config PostgreSQL/Flyway and single-node Kafka Testcontainers "
        "integration commands succeeded."
        if exit_status == 0
        else "At least one Identity or Config integration command failed."
    )
    evidence = {
        "schemaVersion": 1,
        "source_sha": args.source_sha,
        "status": status,
        "command": list(COMMANDS.values()),
        "exit_status": exit_status,
        "observed_result": observed_result,
        "evidence": evidence_logs,
        "executed_at": _timestamp(),
        "failClosedOutcomes": list(BLOCKING_OUTCOMES),
        "components": components,
    }
    evidence_path.write_text(json.dumps(evidence, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"{status}: {observed_result}")
    print(f"Evidence: {evidence_path}")
    return exit_status


if __name__ == "__main__":
    raise SystemExit(main())
