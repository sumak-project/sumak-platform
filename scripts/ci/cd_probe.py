"""Read-only Learner Lab credential preflight for deployment jobs."""
import json
import os
import re
import subprocess
import uuid
from contextlib import nullcontext
from datetime import datetime, timezone
from pathlib import Path

try:
    from opentelemetry import metrics, trace
except ImportError:
    trace = None


def probe(env, run=subprocess.run):
    keys = ("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN")
    if not all(env.get(key, "").strip() for key in keys):
        return False
    expected = env.get("EXPECTED_AWS_ACCOUNT_ID", "")
    if not re.fullmatch(r"[0-9]{12}", expected):
        raise RuntimeError("Missing or invalid account configuration")
    result = run(["aws", "sts", "get-caller-identity", "--query", "Account", "--output", "text",
                  "--region", "us-east-1", "--no-cli-pager"],
                 env=env, capture_output=True, text=True, timeout=30, check=False)
    if result.returncode:
        if re.search(r"\b(ExpiredToken(?:Exception)?|InvalidClientTokenId|InvalidToken|"
                     r"UnrecognizedClientException|SignatureDoesNotMatch|RequestExpired)\b", result.stderr):
            return False
        raise RuntimeError("STS unavailable or access denied")
    if result.stdout.strip() != expected:
        raise RuntimeError("Unexpected AWS account")
    return True


def main():
    span = trace.get_tracer("sumak.cd").start_as_current_span("cd.probe") if trace else nullcontext()
    with span as active:
        ctx = active.get_span_context() if active else None
        target = os.getenv("TARGET_ENV", "unknown")
        try:
            ready = probe(os.environ)
        except (OSError, subprocess.SubprocessError, RuntimeError):
            ready = None
        status = "ERROR" if ready is None else "READY" if ready else "SKIPPED"
        print(json.dumps(dict(timestamp=datetime.now(timezone.utc).isoformat(),
                              level="ERROR" if ready is None else "INFO" if ready else "WARN",
                              service="sumak-cd", version="1", environment=target, operation="cd.probe",
                              message=status, correlation_id=os.getenv("GITHUB_RUN_ID") or str(uuid.uuid4()),
                              trace_id=f"{ctx.trace_id:032x}" if ctx and ctx.is_valid else None,
                              span_id=f"{ctx.span_id:016x}" if ctx and ctx.is_valid else None)))
        if trace:
            metrics.get_meter("sumak.cd").create_counter("cd.probes").add(
                1, {"environment": target, "status": status})
        if ready is None:
            print("::error::Check the approved account, STS access and connectivity.")
            return 1
        with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
            print(f"ready={str(ready).lower()}", file=output)
        if not ready:
            notice = (f"{target}: deployment SKIPPED and pending. Refresh temporary credentials "
                      "and retry via workflow_dispatch.")
            print("::notice::" + notice)
            with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a") as summary:
                print(notice, file=summary)
        return 0


if __name__ == "__main__":
    raise SystemExit(main())
