"""Account-bound n8n provisioning; no plaintext in CLI arguments or files."""
import json
import pathlib
import re
import subprocess
import uuid
from contextlib import contextmanager, nullcontext
from datetime import datetime, timezone

try:
    from opentelemetry import metrics, trace
except ImportError:
    trace = None

PROFILES = {"dev": "sumak-dev-integration", "qa": "sumak-qa", "prod": "sumak-prod-core"}
ACCOUNTS_MAP = pathlib.Path(__file__).resolve().parents[3] / "infra/accounts-map.yaml"


def mapped_account(profile, path=ACCOUNTS_MAP):
    """12-digit accountId of `profile` in infra/accounts-map.yaml; None when missing, pending or masked."""
    current = None
    try:
        lines = path.read_text(encoding="utf-8").splitlines()
    except OSError:
        return None
    for line in lines:
        found = re.match(r"\s*(?:-\s*)?(profile|accountId):\s*[\"']?([^\"'\s]+)", line)
        if not found:
            continue
        if found[1] == "profile":
            current = found[2]
        elif current == profile:
            return found[2] if re.fullmatch(r"\d{12}", found[2]) else None
    return None


ACCOUNTS = {environment: mapped_account(profile) for environment, profile in PROFILES.items()}


def verify(environment, profile):
    if profile != PROFILES[environment]:
        raise RuntimeError("wrong profile")
    account = subprocess.run(
        ["aws", "--profile", profile, "--region", "us-east-1", "sts", "get-caller-identity",
         "--query", "Account", "--output", "text"],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, check=True)
    if account.stdout.strip() != ACCOUNTS[environment]:
        raise RuntimeError("wrong account")


@contextmanager
def provisioning(environment, profile, operation):
    span = trace.get_tracer("sumak.n8n").start_as_current_span(
        operation, record_exception=False, set_status_on_exception=False) if trace else nullcontext()
    with span as active:
        ctx = active.get_span_context() if active else None
        fields = dict(service="sumak-n8n", version="1", environment=environment,
                      operation=operation, correlation_id=str(uuid.uuid4()),
                      trace_id=f"{ctx.trace_id:032x}" if ctx and ctx.is_valid else None,
                      span_id=f"{ctx.span_id:016x}" if ctx and ctx.is_valid else None)

        def log(level, message):
            print(json.dumps(dict(fields, timestamp=datetime.now(timezone.utc).isoformat(),
                                  level=level, message=message)))

        log("INFO", "Checking n8n provisioning account")
        try:
            verify(environment, profile)
            yield
        except Exception:
            log("ERROR", "Provisioning failed")
            raise RuntimeError("n8n provisioning failed") from None
        else:
            log("INFO", "Provisioning request completed")
        finally:
            if trace:
                metrics.get_meter("sumak.n8n").create_counter("n8n.provisioning.requests").add(
                    1, {"environment": environment, "operation": operation})


def put_secret(profile, name, value, overwrite=True):
    request = {"Name": name, "Value": value, "Type": "SecureString", "Overwrite": overwrite}
    subprocess.run(
        ["aws", "--profile", profile, "--region", "us-east-1", "ssm", "put-parameter",
         "--cli-input-json", "file:///dev/stdin"],
        input=json.dumps(request), text=True, check=True,
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
