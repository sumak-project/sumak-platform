#!/usr/bin/env python3
"""Sign and post one synthetic notification to the local n8n webhook.

Reads secrets from the environment or the ignored .env file and never prints them.
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import hmac
import json
import os
import pathlib
import secrets
import sys
import urllib.error
import urllib.request
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[1]


def setting(name: str, default: str = "") -> str:
    if os.environ.get(name):
        return os.environ[name]
    env_file = ROOT / ".env"
    if env_file.is_file():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            key, separator, value = line.partition("=")
            if separator and key.strip() == name and value.strip():
                return value.strip()
    return default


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


def post(url: str, body: bytes, credential: str, key: str) -> tuple[int, str]:
    signature = "v1=" + hmac.new(key.encode(), body, hashlib.sha256).hexdigest()
    request = urllib.request.Request(
        url,
        data=body,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "X-Sumak-Credential": credential,
            "X-Sumak-Signature": signature,
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--delivery-id", help="repeat an id to check deduplication")
    parser.add_argument("--version", type=int, default=1, help="synthetic rule version")
    arguments = parser.parse_args()

    credential = setting("SUMAK_NOTIFY_WEBHOOK_CREDENTIAL")
    key = setting("SUMAK_NOTIFY_WEBHOOK_HMAC_KEY")
    if not credential or not key:
        print("webhook secrets are not set; run scripts/init_env.py", file=sys.stderr)
        return 2
    url = f"http://127.0.0.1:{setting('N8N_PORT', '5679')}/hooks/v1/notify-telegram"
    delivery_id = arguments.delivery_id or str(uuid.uuid4())
    body = json.dumps(notification(delivery_id, arguments.version)).encode()
    status, response = post(url, body, credential, key)
    print(status, response)
    return 0 if status == 200 and '"outcome":"SENT"' in response else 1


if __name__ == "__main__":
    sys.exit(main())
