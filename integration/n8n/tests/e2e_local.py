#!/usr/bin/env python3
"""Local end-to-end check of the workflow against a stub Telegram API. Requires Docker.

Runs a throwaway compose project on free loopback ports with synthetic secrets and removes its
containers and volume afterwards. It proves nothing about the real Telegram API.
"""

from __future__ import annotations

import concurrent.futures
import datetime as dt
import json
import os
import pathlib
import secrets
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import send_test  # noqa: E402

PROJECT = f"sumak-n8n-e2e-{os.getpid()}"
CHAT_ID = "-1000000000001"
TOKEN = "123456:synthetic-" + secrets.token_hex(8)
failures: list[str] = []


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


N8N_PORT, STUB_PORT = free_port(), free_port()
CREDENTIAL, KEY = secrets.token_hex(32), secrets.token_hex(32)
URL = f"http://127.0.0.1:{N8N_PORT}/hooks/v1/notify-telegram"


def check(name: str, condition: bool, detail: object = "") -> None:
    print(("PASS " if condition else "FAIL ") + name + ("" if condition else f": {detail}"))
    if not condition:
        failures.append(name)


def compose(env_file: str, *arguments: str) -> str:
    command = [
        "docker", "compose", "-p", PROJECT, "--project-directory", str(ROOT),
        "--env-file", env_file, "-f", str(ROOT / "docker-compose.yml"),
        "-f", str(ROOT / "tests/docker-compose.stub.yml"), *arguments,
    ]
    # The shell environment would otherwise override the synthetic env file.
    clean = {
        k: v for k, v in os.environ.items()
        if not k.startswith(("SUMAK_", "TELEGRAM_", "N8N_", "STUB_"))
    }
    result = subprocess.run(command, capture_output=True, text=True, env=clean, check=False)
    if result.returncode:
        raise RuntimeError(f"compose {arguments[0]} failed: {result.stderr[-2000:]}")
    return result.stdout + result.stderr


def calls() -> list[dict]:
    with urllib.request.urlopen(f"http://127.0.0.1:{STUB_PORT}/calls", timeout=5) as response:
        return json.load(response)


def post(body: bytes, credential: str = CREDENTIAL, key: str = KEY) -> tuple[int, dict]:
    status, text = send_test.post(URL, body, credential, key)
    try:
        return status, json.loads(text)
    except ValueError:
        return status, {"raw": text}


def request(delivery_id: str | None = None, version: int = 1, **changes) -> bytes:
    body = send_test.notification(delivery_id or str(uuid.uuid4()), version)
    variables = changes.pop("variables", {})
    replacement = changes.pop("variables_replace", None)
    body.update(changes)
    body["variables"].update(variables)
    if replacement is not None:
        body["variables"] = replacement
    return json.dumps(body).encode()


def wait_ready() -> None:
    """A signed but disallowed request answers 422 once the workflow is published."""
    deadline = time.monotonic() + 180
    while time.monotonic() < deadline:
        try:
            calls()  # The stub must be listening too.
            if post(request(templateCode="NOT_A_TEMPLATE"))[0] == 422:
                return
        except OSError:
            pass
        time.sleep(2)
    raise RuntimeError("n8n did not become ready")


def result(delivery_id: str, outcome: str, duplicate: bool) -> dict:
    return {"deliveryId": delivery_id, "outcome": outcome, "duplicate": duplicate}


def security_cases() -> None:
    before = len(calls())
    shifted = lambda s: (dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=s)).strftime(
        "%Y-%m-%dT%H:%M:%SZ")
    cases = [
        ("wrong credential", post(request(), credential="wrong"), 401, "UNAUTHENTICATED"),
        ("wrong signing key", post(request(), key="wrong"), 401, "UNAUTHENTICATED"),
        ("stale sentAt", post(request(sentAt=shifted(-330))), 401, "STALE_OR_REPLAYED"),
        ("future sentAt", post(request(sentAt=shifted(330))), 401, "STALE_OR_REPLAYED"),
        ("oversized body", post(request(padding="x" * 5000)), 413, "PAYLOAD_TOO_LARGE"),
        ("extra field", post(request(note="x")), 400, "MALFORMED_REQUEST"),
        ("short chat id", post(request(chatId="1")), 400, "MALFORMED_REQUEST"),
        ("non-digit chat id", post(request(chatId="12345a")), 400, "MALFORMED_REQUEST"),
        ("numeric chat id", post(request(chatId=123456)), 400, "MALFORMED_REQUEST"),
        ("chat id on the test destination",
         post(request(chatId="123456789")), 422, "NOT_ALLOWED"),
        ("bad nonce", post(request(nonce="abc")), 400, "MALFORMED_REQUEST"),
        ("bad delivery id", post(request("not-a-uuid")), 400, "MALFORMED_REQUEST"),
        ("unknown template", post(request(templateCode="FREE_TEXT")), 422, "NOT_ALLOWED"),
        ("unknown destination", post(request(destinationRef="OTHER")), 422, "NOT_ALLOWED"),
        ("unknown rule", post(request(variables={"ruleCode": "OTHER"})), 422, "NOT_ALLOWED"),
        ("extra variable", post(request(variables={"note": "free text"})), 422, "NOT_ALLOWED"),
        ("invalid version", post(request(variables={"ruleVersion": 0})), 422, "NOT_ALLOWED"),
        ("markup in time", post(request(variables={"effectiveFrom": "<b>x</b>"})),
         422, "NOT_ALLOWED"),
    ]
    for name, (status, body), expected, code in cases:
        check(name, status == expected and body == {"errorCode": code}, (status, body))
    try:
        unsigned = urllib.request.Request(URL, data=request(), method="POST",
                                          headers={"Content-Type": "application/json"})
        urllib.request.urlopen(unsigned, timeout=10)
        check("missing headers", False, "accepted")
    except urllib.error.HTTPError as error:
        check("missing headers", error.code == 401, error.code)
    status, body = post(b"{not json")
    # n8n rejects unparseable JSON before the workflow runs, with 422 instead of the contract's 400.
    check("invalid JSON rejected", status == 422, (status, body))
    check("no rejected request reached Telegram", len(calls()) == before, calls()[before:])
    replayed = request()
    first = post(replayed)
    second = post(replayed)
    check("reused nonce", first[0] == 200 and second == (401, {"errorCode": "STALE_OR_REPLAYED"}),
          (first, second))
    check("replay sent once", len(calls()) == before + 1, len(calls()) - before)


def delivery_cases(env: str) -> str:
    delivery = str(uuid.uuid4())
    before = len(calls())
    response = post(request(delivery, 7))
    check("valid request is SENT", response == (200, result(delivery, "SENT", False)), response)
    sent = calls()[before:]
    check("one templated message to the test chat",
          len(sent) == 1 and sent[0]["chat_id"] == CHAT_ID and sent[0]["text"]
          == "[SUMAK LOCAL] Rule AGE_THRESHOLDS version 7 published. "
             "Effective from 2026-11-30T05:00:00Z.", sent)
    repeats = [post(request(delivery, 7)) for _ in range(5)]
    check("five duplicates send nothing",
          repeats == [(200, result(delivery, "SENT", True))] * 5 and len(calls()) == before + 1,
          repeats)
    response = post(request(delivery, 8))
    check("same id, other content is a conflict",
          response == (409, {"errorCode": "IDEMPOTENCY_CONFLICT"}), response)

    for version, outcome in ((400, "FAILED"), (403, "FAILED"), (500, "UNKNOWN"),
                             (502, "UNKNOWN"), (599, "UNKNOWN"), (701, "UNKNOWN")):
        identifier, before = str(uuid.uuid4()), len(calls())
        started = time.monotonic()
        first = post(request(identifier, version))
        second = post(request(identifier, version))
        label = f"Telegram case {version} is {outcome} and not resent"
        if version == 701:
            check("HTTP sender timeout is enforced", time.monotonic() - started < 10,
                  time.monotonic() - started)
        check(label,
              first == (200, result(identifier, outcome, False))
              and second == (200, result(identifier, outcome, True))
              and len(calls()) == before + 1, (first, second, len(calls()) - before))
        if version == 701:
            query_record = (
                "const fs=require('fs');const p='/home/node/.n8n/sumak-notify/deliveries/"
                + identifier + ".json';console.log(fs.readFileSync(p,'utf8'))"
            )
            stored_record = compose(env, "exec", "-T", "n8n", "node", "-e", query_record)
            try:
                record = json.loads(stored_record.strip().splitlines()[-1])
                safe_record = (
                    record.get("state") == "UNKNOWN"
                    and set(record) == {"digest", "state", "attempt", "startedAt"}
                    and not any(value in stored_record for value in (TOKEN, CHAT_ID, KEY))
                )
            except (ValueError, IndexError):
                safe_record = False
            check("timeout terminal record is persisted without sensitive contents",
                  safe_record, stored_record)

    login = str(uuid.uuid4())
    body = request(login, templateCode="LOGIN_SUCCEEDED",
                   variables_replace={"occurredAt": "2026-11-30T05:00:00Z"})
    before = len(calls())
    response = post(body)
    sent = calls()[before:]
    check("login notification is SENT without personal data",
          response == (200, result(login, "SENT", False)) and len(sent) == 1
          and sent[0]["text"] == "[SUMAK LOCAL] Someone logged in at 2026-11-30T05:00:00Z.",
          (response, sent))
    before = len(calls())
    response = post(request(templateCode="LOGIN_SUCCEEDED", variables_replace={
        "occurredAt": "2026-11-30T05:00:00Z", "username": "someone"}))
    check("login notification rejects extra variables",
          response == (422, {"errorCode": "NOT_ALLOWED"}) and len(calls()) == before, response)

    identifier, before = str(uuid.uuid4()), len(calls())
    first = post(request(identifier, 429))
    second = post(request(identifier, 429))
    check("rate limit is RETRY and a repeat sends again",
          first == (503, result(identifier, "RETRY", False)) and second == first
          and len(calls()) == before + 2, (first, second, len(calls()) - before))

    identifier, before = str(uuid.uuid4()), len(calls())
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        burst = list(pool.map(lambda _: post(request(identifier, 700)), range(8)))
    statuses = sorted(status for status, _ in burst)
    check("concurrent duplicates send once",
          statuses == [200] + [202] * 7 and len(calls()) == before + 1,
          (statuses, len(calls()) - before))
    return delivery


def recipient_cases(env: str) -> None:
    """Per-recipient routing (contract 1.2.0) and the new Spanish templates."""
    recipient = "987654321"
    delivery, before = str(uuid.uuid4()), len(calls())
    login = {"occurredAt": "2026-11-30T05:00:00Z"}
    body = request(delivery, templateCode="LOGIN_SUCCEEDED", destinationRef="RECIPIENT_CHAT",
                   chatId=recipient, variables_replace=login)
    response = post(body)
    sent = calls()[before:]
    check("RECIPIENT_CHAT with chatId routes to that chat",
          response == (200, result(delivery, "SENT", False)) and len(sent) == 1
          and sent[0]["chat_id"] == recipient, (response, sent))
    before = len(calls())
    fallback = post(request(templateCode="LOGIN_SUCCEEDED", destinationRef="RECIPIENT_CHAT",
                            variables_replace=login))
    check("RECIPIENT_CHAT without chatId falls back to the test chat",
          fallback[0] == 200 and calls()[before:][0]["chat_id"] == CHAT_ID, fallback)
    other = str(uuid.uuid4())
    changed = post(request(other, templateCode="LOGIN_SUCCEEDED", destinationRef="RECIPIENT_CHAT",
                           chatId=recipient, variables_replace=login))
    changed_chat = post(request(other, templateCode="LOGIN_SUCCEEDED",
                                destinationRef="RECIPIENT_CHAT", chatId="555555555",
                                variables_replace=login))
    check("same id with another chat is a conflict",
          changed[0] == 200 and changed_chat == (409, {"errorCode": "IDEMPOTENCY_CONFLICT"}),
          (changed, changed_chat))
    expected = {
        "IDENTITY_LINKED": "Tu identidad fue vinculada a tu cuenta SUMAK.",
        "ROLE_ASSIGNMENT_CHANGED": "Cambi\u00f3 la asignaci\u00f3n de roles de tu cuenta.",
        "ACCOUNT_SUSPENDED": "Tu cuenta SUMAK fue suspendida.",
        "PROFILE_COMPLETED": "Tu perfil fue completado.",
        "PROFILE_UPDATED": "Tu perfil fue actualizado.",
        "CONSENT_CHANGED": "Cambi\u00f3 tu consentimiento de datos.",
        "LOGOUT_SUCCEEDED": "Cerraste sesi\u00f3n en SUMAK.",
        "SESSION_REPLACED": "Tu sesi\u00f3n se cerr\u00f3 porque iniciaste sesi\u00f3n en otro dispositivo.",
    }
    for code, text in expected.items():
        before = len(calls())
        variables = dict(login, **({"status": "ACCEPTED"} if code == "CONSENT_CHANGED" else {}))
        response = post(request(templateCode=code, destinationRef="RECIPIENT_CHAT",
                                chatId=recipient, variables_replace=variables))
        sent = calls()[before:]
        check(f"template {code} is sent in Spanish",
              response[0] == 200 and len(sent) == 1 and sent[0]["chat_id"] == recipient
              and sent[0]["text"].startswith(f"[SUMAK LOCAL] {text}"), (response, sent))
    before = len(calls())
    bad = [
        post(request(templateCode="PROFILE_UPDATED", destinationRef="RECIPIENT_CHAT",
                     variables_replace=dict(login, status="<b>x</b>"))),
        post(request(templateCode="PROFILE_UPDATED", destinationRef="RECIPIENT_CHAT",
                     variables_replace=dict(login, note="free"))),
    ]
    check("new templates reject markup and extra variables",
          bad == [(422, {"errorCode": "NOT_ALLOWED"})] * 2 and len(calls()) == before, bad)
    record = (
        "const fs=require('fs');const d='/home/node/.n8n/sumak-notify/deliveries/';"
        "console.log(fs.readdirSync(d).map(f=>fs.readFileSync(d+f,'utf8')).join('\\n'))"
    )
    stored = compose(env, "exec", "-T", "n8n", "node", "-e", record)
    check("state files never hold a chat id", recipient not in stored and "555555555" not in stored)


def main() -> int:
    with tempfile.TemporaryDirectory() as directory:
        env_file = pathlib.Path(directory) / "e2e.env"
        env_file.write_text("\n".join([
            f"N8N_PORT={N8N_PORT}", f"STUB_PORT={STUB_PORT}", f"TELEGRAM_BOT_TOKEN={TOKEN}",
            f"SUMAK_TELEGRAM_TEST_CHAT_ID={CHAT_ID}",
            f"SUMAK_NOTIFY_WEBHOOK_CREDENTIAL={CREDENTIAL}",
            f"SUMAK_NOTIFY_WEBHOOK_HMAC_KEY={KEY}", "",
        ]), encoding="utf-8")
        env = str(env_file)
        try:
            compose(env, "up", "-d")
            wait_ready()
            security_cases()
            delivery = delivery_cases(env)
            recipient_cases(env)

            compose(env, "restart", "n8n")
            wait_ready()
            before = len(calls())
            response = post(request(delivery, 7))
            check("dedup record survives a restart",
                  response == (200, result(delivery, "SENT", True)) and len(calls()) == before,
                  response)

            compose(env, "stop", "telegram-stub")
            identifier = str(uuid.uuid4())
            response = post(request(identifier))
            check("unresolvable Telegram host is RETRY",
                  response == (503, result(identifier, "RETRY", False)), response)
            compose(env, "start", "telegram-stub")
            time.sleep(2)
            identifier = str(uuid.uuid4())
            response = post(request(identifier))
            check("a new delivery succeeds after recovery",
                  response == (200, result(identifier, "SENT", False)), response)

            logs = compose(env, "logs", "--no-color", "n8n")
            check("logs hold no secret or chat id",
                  not any(v in logs for v in (TOKEN, CREDENTIAL, KEY, CHAT_ID, "987654321")))
            query = (
                "const{DatabaseSync}=require('node:sqlite');"
                "const d=new DatabaseSync('/home/node/.n8n/database.sqlite',{readOnly:true});"
                "console.log('left='+d.prepare('select count(*) c from execution_data').get().c)"
            )
            deadline = time.monotonic() + 150
            while True:
                stored = compose(env, "exec", "-T", "n8n", "node", "-e", query)
                if "left=0" in stored or time.monotonic() > deadline:
                    break
                time.sleep(10)
            check("execution data is removed", "left=0" in stored, stored)
        finally:
            if failures:
                print(compose(env, "logs", "--no-color", "--tail", "40", "n8n"))
            compose(env, "down", "-v", "--remove-orphans")
    print(f"{len(failures)} failed")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
