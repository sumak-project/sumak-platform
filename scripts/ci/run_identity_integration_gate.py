#!/usr/bin/env python3
"""Run bounded Identity SQL integration tests and emit fail-closed evidence."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path


SOURCE_SHA = re.compile(r"^[0-9a-f]{40}$")
COMMAND_TEXT = "./gradlew :services:identity-svc:integrationTest --no-daemon"
COMMAND = tuple(COMMAND_TEXT.split())
BLOCKING_OUTCOMES = ("missing", "failed", "skipped", "cancelled", "NOT_RUN")


def _timestamp() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Execute Identity PostgreSQL integration tests and record evidence."
    )
    parser.add_argument("--root", type=Path, default=Path.cwd())
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    args = parser.parse_args()

    if not SOURCE_SHA.fullmatch(args.source_sha):
        print("Integration gate blocked: source SHA must contain 40 lowercase hex characters")
        return 2

    root = args.root.resolve()
    evidence_path = args.evidence.resolve()
    log_path = evidence_path.with_name(
        f"identity-integration-{args.source_sha}.log"
    )
    evidence_path.parent.mkdir(parents=True, exist_ok=True)

    completed = subprocess.run(
        COMMAND,
        cwd=root,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        check=False,
    )
    log_path.write_text(completed.stdout, encoding="utf-8")
    exit_status = completed.returncode
    if exit_status == 0:  # Only a zero SQL command exit can yield SQL PASS.
        sql_status = "PASS"
    else:
        sql_status = "FAIL"
    sql_result = (
        "Identity PostgreSQL Testcontainers/Flyway integration command succeeded."
        if exit_status == 0
        else "Identity PostgreSQL integration command failed; inspect sanitized log."
    )

    broker_status = "BLOCKED_CONTRACT"
    broker_result = (
        "Kafka/Rabbit integration implementation is missing; broker execution is NOT_RUN."
    )
    overall_status = "BLOCKED_CONTRACT" if exit_status == 0 else "FAIL"
    observed_result = (
        "SQL evidence executed, but the integration gate is blocked by missing "
        "Kafka/Rabbit coverage."
        if exit_status == 0
        else "SQL execution failed and broker coverage is missing."
    )
    evidence = {
        "schemaVersion": 1,
        "source_sha": args.source_sha,
        "status": overall_status,
        "command": COMMAND_TEXT,
        "exit_status": exit_status,
        "observed_result": observed_result,
        "evidence": [log_path.name],
        "executed_at": _timestamp(),
        "failClosedOutcomes": list(BLOCKING_OUTCOMES),
        "components": {
            "sql": {
                "status": sql_status,
                "image": "postgres:16-alpine",
                "observed_result": sql_result,
                "evidence": [log_path.name],
            },
            "broker": {
                "status": broker_status,
                "observed_result": broker_result,
                "evidence": [],
            },
        },
    }
    evidence_path.write_text(
        json.dumps(evidence, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )
    print(f"{overall_status}: {observed_result}")
    print(f"Evidence: {evidence_path}")

    # A successful SQL command is not an overall integration PASS while the
    # mandatory Kafka/Rabbit portion is absent.
    return exit_status if exit_status != 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
