#!/usr/bin/env python3
"""Run the integration tests of all thirteen services and verify JUnit evidence (fail-closed)."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path


SOURCE_SHA = re.compile(r"^[0-9a-f]{40}$")
# Single source of truth for the promotion integration gate scope. The workflow artifact
# paths in promotion-integration-gate.yml must list the same services (unit-tested).
SERVICES = (
    "identity-svc",
    "config-svc",
    "citizen-profile-svc",
    "notification-svc",
    "incident-svc",
    "geo-svc",
    "budget-svc",
    "works-svc",
    "media-svc",
    "registry-svc",
    "vote-eligibility-svc",
    "vote-ballot-svc",
    "vote-tally-svc",
    "engagement-svc",
)
COMMANDS = {
    service: (
        f"./gradlew :services:{service}:cleanIntegrationTest "
        f":services:{service}:integrationTest --no-daemon --no-build-cache"
    )
    for service in SERVICES
}
BLOCKING_OUTCOMES = ("missing", "failed", "skipped", "cancelled", "NOT_RUN")
# An absent broker remains BLOCKED_CONTRACT/NOT_RUN and must never yield PASS.
FAIL_CLOSED_STATUSES = ("BLOCKED_CONTRACT", "NOT_RUN", "FAIL")


def _timestamp() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def reports_pass(directory: Path) -> bool:
    count = 0
    try:
        for report in directory.glob("TEST-*.xml"):
            suite = ET.parse(report).getroot()
            if suite.tag != "testsuite" or any(
                int(suite.attrib[field]) != 0 for field in ("errors", "failures", "skipped")
            ):
                return False
            count += int(suite.attrib["tests"])
    except (ET.ParseError, KeyError, ValueError, OSError):
        return False
    return count > 0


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
        reports = root / "services" / service / "build/test-results/integrationTest"
        # A previous invocation must not mask a NO-SOURCE task.
        for previous in reports.glob("TEST-*.xml"):
            previous.unlink()
        print(f"Running {service} integration tests", flush=True)
        completed = subprocess.run(
            command.split(), cwd=root, text=True, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, check=False,
        )
        log_path = evidence_path.with_name(f"{service}-integration-{args.source_sha}.log")
        log_path.write_text(completed.stdout, encoding="utf-8")
        evidence_logs.append(log_path.name)
        if completed.returncode == 0 and reports_pass(reports):
            component_status = "PASS"
        else:
            component_status = "FAIL"
            exit_status = max(exit_status, completed.returncode, 1)
            print(f"{service}: command failed or JUnit evidence missing, invalid or incomplete")
        components[service] = {
            "status": component_status,
            "command": command,
            "exit_status": completed.returncode,
            "infrastructure": "Testcontainers (images pinned in each service integration tests)",
            "observed_result": (
                f"{service} Testcontainers integration command succeeded."
                if component_status == "PASS"
                else f"{service} integration command or JUnit evidence failed."
            ),
            "evidence": [log_path.name],
        }

    status = "PASS" if exit_status == 0 else "FAIL"
    observed_result = (
        f"All {len(SERVICES)} services' Testcontainers integration commands succeeded."
        if exit_status == 0
        else "At least one integration command or JUnit report failed validation."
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
