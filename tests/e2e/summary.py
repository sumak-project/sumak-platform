#!/usr/bin/env python3
"""Print a short Markdown summary of one test report for the CI job summary."""

from __future__ import annotations

import json
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path


REPOSITORY = Path(__file__).resolve().parents[2]
COMPONENTS = (
    "libs/sumak-logging",
    "libs/sumak-messaging",
    "libs/sumak-observability",
    "libs/sumak-resilience",
    "libs/sumak-service-support",
    "services/citizen-profile-svc",
    "services/identity-svc",
    "services/config-svc",
    "platform/api-gateway",
    "platform/bff-admin",
)


def unit() -> tuple[list[str], bool]:
    passed = True
    lines = ["## Unit tests", "", "| Component | Tests | Failed | Skipped |", "|---|---|---|---|"]
    for component in COMPONENTS:
        reports = (REPOSITORY / component / "build/test-results/test").glob("TEST-*.xml")
        suites = [ElementTree.parse(report).getroot() for report in reports]
        if not suites:
            passed = False
            lines.append(f"| {component} | NOT_RUN | - | - |")
            continue
        total, failures, errors, skipped = (
            sum(int(suite.get(name, 0)) for suite in suites)
            for name in ("tests", "failures", "errors", "skipped")
        )
        lines.append(f"| {component} | {total} | {failures + errors} | {skipped} |")
        if total <= skipped or failures or errors:
            passed = False
    return lines, passed


def cases(title: str, path: Path) -> list[str]:
    if not path.is_file():
        return [f"## {title}", "", "NOT_RUN: no report was produced."]
    report = json.loads(path.read_text(encoding="utf-8"))
    counted = ", ".join(f"{status} {count}" for status, count in report["summary"].items())
    lines = [f"## {title}", "", counted, "", "| Status | Case | Detail |", "|---|---|---|"]
    for row in report["results"]:
        if row["status"] != "PASS":
            detail = row["detail"].replace("|", "/")[:200]
            lines.append(f"| {row['status']} | {row['case']} | {detail} |")
    return lines


def load(path: Path) -> list[str]:
    if not path.is_file():
        return ["## Load test", "", "NOT_RUN: no evidence was produced."]
    evidence = json.loads(path.read_text(encoding="utf-8"))
    lines = [
        "## Load test", "", f"Status: **{evidence['status']}**", "",
        evidence["observed_result"], "", "| Metric | Value |", "|---|---|",
        f"| Virtual users / duration | {evidence['concurrency']} / {evidence['duration']} |",
        f"| Threshold p95 (ms) | {evidence['latency']['max_p95_ms']} |",
        f"| Threshold HTTP error rate | {evidence['error']['max_http_error_rate']} |",
    ]
    summary = path.with_suffix(".summary.json")
    if summary.is_file():
        metrics = json.loads(summary.read_text(encoding="utf-8"))["metrics"]
        requests, latency = metrics["http_reqs"], metrics["http_req_duration"]
        checks = metrics.get("checks", {})
        lines += [
            f"| HTTP requests | {requests['count']} ({requests['rate']:.1f}/s) |",
            f"| Latency avg / med / p95 / max (ms) | {latency['avg']:.1f} / {latency['med']:.1f} "
            f"/ {latency['p(95)']:.1f} / {latency['max']:.1f} |",
            f"| HTTP error rate | {metrics['http_req_failed']['value']} |",
            f"| Checks passed / failed | {checks.get('passes')} / {checks.get('fails')} |",
        ]
    return lines + ["", f"Resources: {evidence['resource']['observation']}", "", evidence["limits"]]


def main() -> int:
    kind = sys.argv[1]
    passed = True
    if kind == "unit":
        lines, passed = unit()
    elif kind == "load":
        lines = load(Path(sys.argv[2]))
    else:
        lines = cases({"functional": "Functional tests", "e2e": "End-to-end tests"}[kind],
                      Path(sys.argv[2]))
    print("\n".join(lines))
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
