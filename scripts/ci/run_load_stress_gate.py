#!/usr/bin/env python3
"""Run a reproducible synthetic k6 workload and emit fail-closed evidence.

This harness never extrapolates local or Learner Lab observations to institutional
capacity. A missing target is BLOCKED_CAPACITY, not a passing result.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
from datetime import datetime, timezone
from pathlib import Path


SHA = re.compile(r"^[0-9a-f]{40}$")
WORKLOAD = """import http from 'k6/http';
import { check } from 'k6';
export const options = { vus: __VUS__, duration: '__DURATION__' };
export default function () {
  const response = http.get(__TARGET__);
  check(response, { 'synthetic health response': (r) => r.status === 200 });
}
"""


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-sha", required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--target", help="synthetic service health URL")
    parser.add_argument("--concurrency", type=int, default=2)
    parser.add_argument("--duration", default="10s")
    parser.add_argument("--synthetic-dataset", default="synthetic-health-v1")
    parser.add_argument("--max-p95-ms", type=float, default=2000.0)
    parser.add_argument("--max-http-error-rate", type=float, default=0.0)
    parser.add_argument(
        "--resource-observation",
        help="Sanitized, contemporaneous target resource observation (for example kubectl top output).",
    )
    parser.add_argument(
        "--resource-observation-status",
        choices=("OBSERVED", "BLOCKED_CAPACITY"),
        default="OBSERVED",
        help="Use BLOCKED_CAPACITY when the approved target cannot expose resource metrics.",
    )
    parser.add_argument(
        "--k6-image",
        default="grafana/k6:latest",
        help="Docker image used when a local k6 binary is unavailable.",
    )
    args = parser.parse_args()
    if not SHA.fullmatch(args.source_sha):
        parser.error("--source-sha must be a full lowercase 40-character Git SHA")
    evidence = args.evidence.resolve()
    evidence.parent.mkdir(parents=True, exist_ok=True)
    log = evidence.with_suffix(".log")
    status = "BLOCKED_CAPACITY"
    exit_status = None
    observed_result = "No approved synthetic runtime target was supplied; workload is NOT_RUN."
    command = "NOT_RUN"
    if args.target:
        k6 = shutil.which("k6")
        script = evidence.with_suffix(".js")
        summary = evidence.with_suffix(".summary.json")
        script.write_text(
            WORKLOAD.replace("__VUS__", str(args.concurrency))
            .replace("__DURATION__", args.duration)
            .replace("__TARGET__", json.dumps(args.target)),
            encoding="utf-8",
        )
        if k6 is not None:
            invocation = [k6, "run", "--summary-export", str(summary), str(script)]
        elif shutil.which("docker") is not None:
            invocation = [
                "docker", "run", "--rm", "--network", "host",
                "--user", f"{os.getuid()}:{os.getgid()}",
                "-v", f"{evidence.parent}:/evidence",
                "-v", f"{script}:/workload.js:ro",
                args.k6_image, "run", "--summary-export", f"/evidence/{summary.name}", "/workload.js",
            ]
        else:
            invocation = []
        if not invocation:
            status = "NOT_RUN"
            observed_result = "Neither k6 nor Docker is available; workload is NOT_RUN."
        else:
            command = " ".join(invocation)
            completed = subprocess.run(invocation, text=True, stdout=subprocess.PIPE,
                                       stderr=subprocess.STDOUT, check=False)
            log.write_text(completed.stdout, encoding="utf-8")
            exit_status = completed.returncode
            metrics = {}
            if summary.exists():
                metrics = json.loads(summary.read_text(encoding="utf-8")).get("metrics", {})
            p95 = metrics.get("http_req_duration", {}).get("p(95)")
            error_rate = metrics.get("http_req_failed", {}).get("value")
            thresholds_ok = (
                isinstance(p95, (int, float)) and p95 <= args.max_p95_ms
                and isinstance(error_rate, (int, float)) and error_rate <= args.max_http_error_rate
            )
            if completed.returncode != 0:
                status = "FAIL"
            elif not thresholds_ok:
                status = "FAIL"
            elif not args.resource_observation or args.resource_observation_status != "OBSERVED":
                status = "BLOCKED_CAPACITY"
            else:
                status = "PASS"
            observed_result = (
                "Synthetic k6 workload completed within the configured latency and error thresholds."
                if status == "PASS" else
                "Synthetic k6 workload did not meet required execution, threshold, or resource-observation evidence."
            )
    document = {
        "version": 1, "gate": "load_stress", "source_sha": args.source_sha,
        "status": status, "command": command, "synthetic_dataset": args.synthetic_dataset,
        "concurrency": args.concurrency, "duration": args.duration,
        "latency": {"max_p95_ms": args.max_p95_ms}, "error": {"max_http_error_rate": args.max_http_error_rate},
        "resource": {
            "status": args.resource_observation_status,
            "observation": args.resource_observation or "NOT_RECORDED",
        }, "observed_result": observed_result,
        "evidence": [path.name for path in (log, evidence.with_suffix(".summary.json")) if path.exists()],
        "exit_status": exit_status,
        "executed_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "limits": "Local observations must not be used to claim institutional capacity.",
    }
    evidence.write_text(json.dumps(document, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"{status}: {observed_result}")
    return 0 if status == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
