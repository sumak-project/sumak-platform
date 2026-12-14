"""Send a synthetic completion event to the verified account's n8n host."""
import hashlib
import hmac
import http.client
import ipaddress
import json
import logging
import secrets
import time
import uuid
from contextlib import nullcontext
from datetime import datetime, timezone
from urllib.parse import urlsplit

import access

try:
    from opentelemetry import metrics, propagate, trace
except ImportError:  # The standalone CLI also runs with only the standard library.
    trace = None


def _now():
    return datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")


def _post(url, body, headers):
    # Never forward credentials on a redirect or expose remote diagnostics.
    endpoint = urlsplit(url)
    connection = http.client.HTTPSConnection(endpoint.hostname, timeout=12)
    try:
        connection.request("POST", endpoint.path, body, headers)
        response = connection.getresponse()
        if response.status != 200:
            raise RuntimeError("webhook rejected")
        return json.loads(response.read(4096))
    finally:
        connection.close()


def https_probe(host):
    """True once the n8n workflow itself answers: an unsigned POST is rejected (400/401) and sends nothing."""
    connection = http.client.HTTPSConnection(host, timeout=10)
    try:
        connection.request("POST", "/hooks/v1/notify-telegram", b"{}", {"Content-Type": "application/json"})
        return connection.getresponse().status in (400, 401)
    except (OSError, http.client.HTTPException):
        return False
    finally:
        connection.close()


def _wait_ready(host, probe, sleep, clock, timeout, environment):
    """A first-boot host still installs Docker, pulls images and obtains its certificate."""
    deadline = clock() + timeout
    while not probe(host):
        if clock() >= deadline:
            access._log(logging.ERROR, "up.notify", "n8n not ready", environment=environment, error_code="n8n_not_ready")
            raise RuntimeError(f"n8n did not answer over HTTPS within {int(timeout)}s; nothing was sent. Check "
                               f"sumak-n8n.service on the host through SSM, then rerun: ./sumak up {environment} --only notify")
        access._log(logging.DEBUG, "up.notify", "waiting for n8n", environment=environment)
        sleep(15)


def send(environment, env, *, runner=access.default_runner, post=_post, probe=None, sleep=time.sleep,
         clock=time.monotonic, ready_timeout=900.0):
    name = environment.name
    if name not in ("qa", "prod"):
        raise RuntimeError("unsupported notification environment")
    delivery = str(uuid.uuid4())
    started = time.monotonic()
    span = trace.get_tracer("sumak.cli").start_as_current_span("up.notify") if trace else nullcontext()

    def aws(*args):
        result = runner(["aws", *args, "--region", access.REGION, "--profile", environment.aws_profile,
                         "--output", "json", "--no-cli-pager"], env)
        if result.returncode:
            raise RuntimeError("lookup failed")
        return json.loads(result.stdout)

    def parameter(key):
        value = aws("ssm", "get-parameter", "--name", f"/sumak/{name}/n8n/{key}",
                    "--with-decryption", "--query", "Parameter.Value")
        if not isinstance(value, str) or not value.strip() or not value.isprintable():
            raise ValueError("invalid parameter")
        return value

    with span as active:
        context = active.get_span_context() if active else None
        fields = dict(environment=name, version="1", correlation_id=delivery,
                      trace_id=f"{context.trace_id:032x}" if context and context.is_valid else None,
                      span_id=f"{context.span_id:016x}" if context and context.is_valid else None)
        access._log(logging.INFO, "up.notify", "starting notification", timestamp=_now(), **fields)
        sent = False
        address = None
        try:
            hosts = aws("ec2", "describe-instances", "--filters", f"Name=tag:Name,Values=sumak-{name}-n8n",
                        "Name=instance-state-name,Values=running", "--query", "Reservations[].Instances[].PublicIpAddress")
            if not isinstance(hosts, list) or len(hosts) != 1:
                raise ValueError("ambiguous host")
            address = ipaddress.IPv4Address(hosts[0])
        except Exception:
            address = None
        if address is not None and probe is not None:
            _wait_ready(f"{address}.sslip.io", probe, sleep, clock, ready_timeout, name)
        try:
            if address is None:
                raise ValueError("no host")
            credential = parameter("webhook-credential")
            key = parameter("webhook-hmac-key")
            if credential == key:
                raise ValueError("reused credentials")
            now = _now()
            body = json.dumps({"deliveryId": delivery, "destinationRef": "SPRINT1_TEST_CHAT",
                               "templateCode": "UP_COMPLETED", "variables": {"occurredAt": now},
                               "sentAt": now, "nonce": secrets.token_hex(16)}).encode()
            headers = {"Content-Type": "application/json", "X-Correlation-Id": delivery,
                       "X-Sumak-Credential": credential,
                       "X-Sumak-Signature": "v1=" + hmac.new(key.encode(), body, hashlib.sha256).hexdigest()}
            if trace:
                propagate.inject(headers)
            reply = post(f"https://{address}.sslip.io/hooks/v1/notify-telegram", body, headers)
            sent = reply.get("deliveryId") == delivery and reply.get("outcome") == "SENT"
        except Exception:
            # Remote exceptions may echo headers. Never export them to logs or spans.
            pass
        fields.update(timestamp=_now(), duration_ms=int((time.monotonic() - started) * 1000))
        if trace:
            metrics.get_meter("sumak.cli").create_counter("sumak.up.notifications").add(
                1, {"environment": name, "sent": sent})
        if not sent:
            access._log(logging.ERROR, "up.notify", "delivery unconfirmed", error_code="notify_failed", **fields)
            raise RuntimeError("notification unconfirmed; reconcile delivery before retry")
        access._log(logging.INFO, "up.notify", "notification sent", **fields)
