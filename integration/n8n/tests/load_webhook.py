#!/usr/bin/env python3
"""Minimal load run of the notification webhook.

Every request repeats one deliveryId, so at most one Telegram message is sent while
authentication, replay, validation and deduplication are exercised on each request.
Reads SUMAK_NOTIFY_WEBHOOK_URL, _CREDENTIAL and _HMAC_KEY from the environment and
never prints them.
"""

from __future__ import annotations

import argparse
import collections
import concurrent.futures
import json
import pathlib
import sys
import time
import uuid

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "scripts"))
from send_test import notification, post, setting  # noqa: E402


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--requests", type=int, default=100)
    parser.add_argument("--concurrency", type=int, default=5)
    arguments = parser.parse_args()
    url = setting("SUMAK_NOTIFY_WEBHOOK_URL")
    credential = setting("SUMAK_NOTIFY_WEBHOOK_CREDENTIAL")
    key = setting("SUMAK_NOTIFY_WEBHOOK_HMAC_KEY")
    if not url or not credential or not key:
        print("webhook URL, credential and HMAC key are required", file=sys.stderr)
        return 2
    delivery_id = str(uuid.uuid4())

    def call(_: int) -> tuple[str, bool, float]:
        body = json.dumps(notification(delivery_id, 1)).encode()
        started = time.monotonic()
        try:
            status, response = post(url, body, credential, key)
            parsed = json.loads(response)
            label = f"{status} {parsed.get('outcome') or parsed.get('code', '')}"
            first_send = status == 200 and parsed.get("duplicate") is False
        except (OSError, ValueError) as error:
            label, first_send = type(error).__name__, False
        return label, first_send, time.monotonic() - started

    started = time.monotonic()
    with concurrent.futures.ThreadPoolExecutor(arguments.concurrency) as pool:
        results = list(pool.map(call, range(arguments.requests)))
    elapsed = time.monotonic() - started
    labels = collections.Counter(label for label, _, _ in results)
    latencies = sorted(latency for _, _, latency in results)
    first_sends = sum(first for _, first, _ in results)

    def percentile(share: float) -> int:
        return round(latencies[int(share * (len(latencies) - 1))] * 1000)

    print(f"requests={arguments.requests} concurrency={arguments.concurrency}")
    print(f"elapsed_s={elapsed:.1f} rps={arguments.requests / elapsed:.1f}")
    print(f"latency_ms p50={percentile(0.5)} p95={percentile(0.95)} max={percentile(1)}")
    print(f"responses={dict(labels)} first_sends={first_sends}")
    accepted = {"200 SENT", "202 IN_PROGRESS"}
    return 0 if first_sends <= 1 and set(labels) <= accepted else 1


if __name__ == "__main__":
    sys.exit(main())
