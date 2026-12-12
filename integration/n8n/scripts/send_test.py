#!/usr/bin/env python3
"""Sign and post one synthetic notification to the local n8n webhook.

Reads synthetic settings from the environment and never prints them.
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import hmac
import http.client
import json
import os
import secrets
import sys
import uuid
from contextlib import nullcontext

from n8n_ssm import trace


def now() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def notification(delivery_id: str, version: int) -> dict:
    return {
        "deliveryId": delivery_id,
        "destinationRef": "SPRINT1_TEST_CHAT",
        "templateCode": "CONFIG_RULE_PUBLISHED",
        "variables": {
            "ruleCode": "AGE_THRESHOLDS",
            "ruleVersion": version,
            "effectiveFrom": "2026-11-30T05:00:00Z",
        },
        "sentAt": now(),
        "nonce": secrets.token_hex(16),
    }


def post(port: int, body: bytes, credential: str, key: str) -> tuple[int, str]:
    signature = "v1=" + hmac.new(key.encode(), body, hashlib.sha256).hexdigest()
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    try:
        connection.request("POST", "/hooks/v1/notify-telegram", body, {
            "Content-Type": "application/json",
            "X-Sumak-Credential": credential,
            "X-Sumak-Signature": signature,
        })
        response = connection.getresponse()
        return response.status, response.read(4096).decode()
    finally:
        connection.close()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--delivery-id", help="repeat an id to check deduplication")
    parser.add_argument("--version", type=int, default=1, help="synthetic rule version")
    arguments = parser.parse_args()

    credential = os.getenv("SUMAK_NOTIFY_WEBHOOK_CREDENTIAL")
    key = os.getenv("SUMAK_NOTIFY_WEBHOOK_HMAC_KEY")
    if not credential or not key:
        print("Inject synthetic webhook settings.", file=sys.stderr)
        return 2
    port = int(os.getenv("N8N_PORT", "5679"))
    delivery_id = str(uuid.UUID(arguments.delivery_id)) if arguments.delivery_id else str(uuid.uuid4())
    body = json.dumps(notification(delivery_id, arguments.version)).encode()
    span = trace.get_tracer("sumak.n8n").start_as_current_span("notify.test") if trace else nullcontext()
    with span as active:
        ctx = active.get_span_context() if active else None
        try:
            status, response = post(port, body, credential, key)
            receipt = json.loads(response)
            sent = status == 200 and receipt.get("deliveryId") == delivery_id and receipt.get("outcome") == "SENT"
        except (OSError, ValueError, AttributeError, http.client.HTTPException):
            sent = False
        print(json.dumps(dict(timestamp=now(), level="INFO" if sent else "ERROR", service="sumak-n8n",
                              version="1", environment="local", operation="notify.test",
                              correlation_id=delivery_id, message="SENT" if sent else "Unconfirmed",
                              duplicate=sent and receipt.get("duplicate") is True,
                              trace_id=f"{ctx.trace_id:032x}" if ctx and ctx.is_valid else None,
                              span_id=f"{ctx.span_id:016x}" if ctx and ctx.is_valid else None)))
        return 0 if sent else 1


if __name__ == "__main__":
    sys.exit(main())
