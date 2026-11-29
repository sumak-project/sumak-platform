#!/usr/bin/env python3
"""Run a reproducible synthetic k6 workload and emit fail-closed evidence.

This harness never extrapolates local or Learner Lab observations to institutional
capacity. A missing target is BLOCKED_CAPACITY, not a passing result.
"""

from __future__ import annotations

import argparse
import json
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
        if k6 is None:
            status = "NOT_RUN"
            observed_result = "k6 is unavailable; workload is NOT_RUN."
        else:
            script = evidence.with_suffix(".js")
            script.write_text(
                WORKLOAD.replace("__VUS__", str(args.concurrency))
                .replace("__DURATION__", args.duration)
                .replace("__TARGET__", json.dumps(args.target)),
                encoding="utf-8",
            )
            command = f"{k6} run --summary-export {evidence.with_suffix('.summary.json')} {script}"
            completed = subprocess.run(command.split(), text=True, stdout=subprocess.PIPE,
                                       stderr=subprocess.STDOUT, check=False)
            log.write_text(completed.stdout, encoding="utf-8")
            exit_status = completed.returncode
            status = "PASS" if completed.returncode == 0 else "FAIL"
            observed_result = (
                "Synthetic k6 workload completed; inspect summary for latency, error, and resource observations."
                if completed.returncode == 0 else "Synthetic k6 workload failed; inspect sanitized log."
            )
    document = {
        "version": 1, "gate": "load_stress", "source_sha": args.source_sha,
        "status": status, "command": command, "synthetic_dataset": args.synthetic_dataset,
        "concurrency": args.concurrency, "duration": args.duration,
        "latency": "k6 summary export when executed", "error": "k6 summary export when executed",
        "resource": "local Docker/host observation only", "observed_result": observed_result,
        "evidence": [log.name] if log.exists() else [], "exit_status": exit_status,
        "executed_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "limits": "Local observations must not be used to claim institutional capacity.",
    }
    evidence.write_text(json.dumps(document, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"{status}: {observed_result}")
    return 0 if status == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
