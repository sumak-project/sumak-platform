"""Render (never execute) the QA browser proxy change from operator inputs."""
import base64
from contextlib import nullcontext
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import sys
import uuid

if __package__:
    from scripts.sumak import access
else:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "sumak"))
    import access

try:
    from opentelemetry import metrics, trace
except ImportError:
    trace = None


def render(origin, webhook_host, alb, certificate):
    host = origin.removeprefix("https://")
    label = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
    if not access.valid_qa_origin(origin) or host == webhook_host:
        raise ValueError("Expected a distinct HTTPS QA origin")
    for name in (host, webhook_host, certificate):
        if len(name) > 253 or not re.fullmatch(rf"{label}(?:\.{label})+", name):
            raise ValueError("Expected a DNS hostname")
    if not re.fullmatch(r"sumak-qa-[0-9]+\.[a-z]{2}-[a-z]+-[0-9]+\.elb\.amazonaws\.com", alb):
        raise ValueError("Expected the QA load balancer")
    here = Path(__file__).resolve().parent
    base = (here.parents[1] / "integration/n8n/deploy/default.conf.template").read_bytes()
    site = (here / "browser.conf.template").read_text()
    for name, value in (("WEB_HOST", host), ("ALB_DNS", alb), ("ALB_CERT_NAME", certificate)):
        site = site.replace("${QA_" + name + "}", value)
    encoded = base64.b64encode(base + site.encode()).decode()
    return f"""set -eu
cd /opt/sumak/n8n
file=default.conf.template
grep -Fxq 'N8N_PUBLIC_HOST={webhook_host}' /run/sumak-n8n/compose.env
sed '/^# Append to the existing ACME site/,$d' "$file" | sha256sum | grep -q '^{hashlib.sha256(base).hexdigest()} '
backup=$(mktemp)
trap 'rm -f "$backup"' EXIT
cp "$file" "$backup"
container=$(docker ps -q --filter label=com.docker.compose.service=nginx --filter volume=/etc/nginx/templates/default.conf.template)
test -n "$container"
test "$(docker inspect -f '{{{{range .Mounts}}}}{{{{if eq .Destination "/etc/nginx/templates/default.conf.template"}}}}{{{{.Source}}}}{{{{end}}}}{{{{end}}}}' "$container")" = "$PWD/$file"
nginx() {{ docker exec "$container" "$@"; }}
load() {{
    nginx /docker-entrypoint.d/20-envsubst-on-templates.sh &&
    nginx nginx -t && nginx nginx -s reload
}}
echo '{encoded}' | base64 -d > "$file"
if ! load; then
    cat "$backup" > "$file"
    load
    exit 1
fi
echo 'QA browser proxy reloaded: https://{host}'
"""


def main(args):
    access.setup_logging()
    if args == ["--check-origin"]:
        return 0 if access.valid_qa_origin(os.getenv("SUMAK_QA_WEB_ORIGIN", "")) else 1
    operation = "qa.browser.render"
    span = trace.get_tracer("sumak.qa").start_as_current_span(operation) if trace else nullcontext()
    with span as active:
        ctx = active.get_span_context() if active else None
        try:
            payload = render(*args) if len(args) == 4 else None
        except (ValueError, OSError):
            payload = None
        print(json.dumps(dict(timestamp=datetime.now(timezone.utc).isoformat(),
                              level="INFO" if payload else "ERROR", service="sumak-qa",
                              version=os.getenv("APP_VERSION", "unknown"), environment="qa",
                              operation=operation, correlation_id=str(uuid.uuid4()),
                              trace_id=f"{ctx.trace_id:032x}" if ctx and ctx.is_valid else None,
                              span_id=f"{ctx.span_id:016x}" if ctx and ctx.is_valid else None,
                              message="Proxy rendered" if payload else "Check QA inputs and templates")),
              file=sys.stderr)
        if trace:
            metrics.get_meter("sumak.qa").create_counter(operation).add(1, {"success": bool(payload)})
        if not payload:
            return 1
        print(payload)
        return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
