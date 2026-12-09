#!/usr/bin/env python3
"""Client path end-to-end tests: token -> api-gateway -> bff-admin /graphql ->
gRPC identity-svc / config-svc -> PostgreSQL, on the ephemeral stack only.

It changes synthetic records, so it refuses anything but the loopback stack.
Passwords and tokens are never printed or written to the report.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
GATEWAY = "http://127.0.0.1:18443"
TOKEN_PATH = "/realms/sumak-dev/protocol/openid-connect/token"
SUPER_ADMIN = "demo-superadmin"
LIMITED = "demo-works-admin"
SUPER_REF = "00000000-0000-4000-8000-0000000000a1"
LIMITED_REF = "00000000-0000-4000-8000-0000000000a2"
WORKS_ROLE = "WORKS_AND_FINANCE_ADMINISTRATOR"
AGES = {"registrationAge": 16, "voteAge": 18, "incidentAge": 14}
FAR_FUTURE = "2999-01-01T00:00:00Z"

IDENTITY_QUERY = "{ myAdminIdentity { accountRef roles { role scope } version } }"
USERS_QUERY = (
    "{ institutionalUsers(first: 10) { edges { node "
    "{ accountRef staffSubject issuer status roles { role scope } version } } } }"
)
AGES_QUERY = "{ ageThresholds { registrationAge voteAge incidentAge ruleVersion } }"
LATEST_QUERY = (
    '{ configuration(keys: ["AGE_THRESHOLDS"], asOf: "' + FAR_FUTURE + '") '
    "{ version effectiveFrom } }"
)
UPDATE_AGES = (
    "mutation($input: UpdateAgeThresholdsInput!) "
    "{ updateAgeThresholds(input: $input) { version status } }"
)
SET_STATUS = (
    "mutation($input: SetInstitutionalUserStatusInput!) "
    "{ setInstitutionalUserStatus(input: $input) { accountRef status version } }"
)
ASSIGN_ROLES = (
    "mutation($input: AssignInstitutionalRolesInput!) "
    "{ assignInstitutionalRoles(input: $input) { accountRef roles { role scope } version } }"
)
LINK_USER = (
    "mutation($input: LinkInstitutionalUserInput!) "
    "{ linkInstitutionalUser(input: $input) { accountRef } }"
)

results: list[dict] = []


def check(case: str, condition: bool, detail: object = "") -> None:
    status = "PASS" if condition else "FAIL"
    text = "" if condition else json.dumps(detail, default=str)[:400]
    results.append({"case": case, "status": status, "detail": text})
    print(f"{status:5} {case} {text}".rstrip(), flush=True)


def http(method: str, path: str, body: bytes | None = None, headers: dict | None = None):
    request = urllib.request.Request(GATEWAY + path, body, headers or {}, method=method)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            status, raw = response.status, response.read()
    except urllib.error.HTTPError as failure:
        status, raw = failure.code, failure.read()
    try:
        return status, json.loads(raw)
    except ValueError:
        return status, None


def token_request(user: str, password: str):
    form = {
        "grant_type": "password",
        "client_id": "sumak-dev-cli",
        "username": user,
        "password": password,
    }
    return http(
        "POST", TOKEN_PATH, urllib.parse.urlencode(form).encode(),
        {"Content-Type": "application/x-www-form-urlencoded"},
    )


def login(user: str) -> str:
    status, body = token_request(user, os.environ["SUMAK_DEMO_PASSWORD_DEV"])
    if status != 200:
        raise RuntimeError(f"login of {user} failed with HTTP {status}")
    return body["access_token"]


def graphql(query: str, token: str | None, variables: dict | None = None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    payload = {"query": query, "variables": variables or {}}
    return http("POST", "/graphql", json.dumps(payload).encode(), headers)


def code(body: dict | None) -> str | None:
    errors = (body or {}).get("errors") or [{}]
    return errors[0].get("extensions", {}).get("code")


def data(reply, field: str):
    status, body = reply
    if status != 200 or not body or body.get("errors"):
        return None
    return body["data"][field]


def sql(database: str, query: str) -> str:
    """Read the owning database directly to prove what was persisted."""
    return subprocess.run(
        [
            "docker", "compose", "--env-file", str(HERE / ".env"), "-f", str(HERE / "compose.yaml"),
            "exec", "-T", "postgres", "psql", "-U", "postgres", "-d", database, "-Atc", query,
        ],
        check=True, capture_output=True, text=True, timeout=60,
    ).stdout.strip()


def account_row(ref: str) -> str:
    return sql("sumak_identity", f"SELECT status, row_version FROM identity_account WHERE id = '{ref}'")


def gateway_boundary() -> None:
    for probe in ("/health/live", "/health/ready"):
        status, body = http("GET", probe)
        check(f"gateway {probe} is UP", status == 200 and body["status"] == "UP", [status, body])
    status, body = token_request(SUPER_ADMIN, "wrong-" + uuid.uuid4().hex)
    check(
        "deny: token with a wrong password",
        status in (400, 401) and (body or {}).get("error") == "invalid_grant",
        [status, body],
    )
    token = login(SUPER_ADMIN)
    header, payload, signature = token.split(".")
    middle = len(signature) // 2
    altered = signature[:middle] + ("A" if signature[middle] != "A" else "B") + signature[middle + 1:]
    for label, value in (
        ("without token", None),
        ("malformed token", "not-a-token"),
        ("altered signature", f"{header}.{payload}.{altered}"),
    ):
        status, body = graphql(IDENTITY_QUERY, value)
        check(f"deny: /graphql {label}", status == 401, [status, body])
    for method, path in (
        ("GET", "/graphql"),
        ("POST", "/graphql/"),
        ("POST", "/graphql?x=1"),
        ("GET", "/admin"),
        ("POST", "/realms/master/protocol/openid-connect/token"),
        ("GET", "/realms/sumak-dev/.well-known/openid-configuration"),
        ("POST", "/sumak.auth.v1.IdentityService/MyAdminIdentity"),
    ):
        status, _ = http(method, path, b"{}" if method == "POST" else None,
                         {"Authorization": f"Bearer {token}"})
        check(f"deny: {method} {path} with a valid token", status in (400, 401, 403, 404), status)
    status, body = graphql("{ __schema { types { name } } }", token)
    check("deny: introspection", code(body) == "VALIDATION_FAILED", [status, body])


def identity_reads(admin: str, limited: str) -> None:
    reply = graphql(IDENTITY_QUERY, admin)
    me = data(reply, "myAdminIdentity")
    check(
        "identity myAdminIdentity as super administrator",
        bool(me) and me["accountRef"] == SUPER_REF
        and [r["role"] for r in me["roles"]] == ["SUPER_ADMINISTRATOR"],
        reply,
    )
    me = data(graphql(IDENTITY_QUERY, limited), "myAdminIdentity")
    check("identity myAdminIdentity as works administrator",
          bool(me) and me["accountRef"] == LIMITED_REF, me)
    reply = graphql(USERS_QUERY, admin)
    users = data(reply, "institutionalUsers")
    refs = {edge["node"]["accountRef"] for edge in users["edges"]} if users else set()
    check("identity institutionalUsers lists the seeded accounts",
          {SUPER_REF, LIMITED_REF} <= refs, reply)
    status, body = graphql(USERS_QUERY, limited)
    check(
        "deny: institutionalUsers as works administrator",
        status == 200 and code(body) == "FORBIDDEN" and not body.get("data"),
        [status, body],
    )


def identity_mutations(admin: str) -> None:
    users = data(graphql(USERS_QUERY, admin), "institutionalUsers")
    target = next(e["node"] for e in users["edges"] if e["node"]["accountRef"] == LIMITED_REF)
    version = target["version"]
    old_token = login(LIMITED)

    def status_input(status: str, expected: int) -> dict:
        return {"input": {
            "userId": LIMITED_REF, "status": status, "reason": "E2E_SYNTHETIC_TEST",
            "expectedVersion": expected, "commandId": str(uuid.uuid4()),
        }}

    def roles_input(assignments: list, expected: int) -> dict:
        return {"input": {
            "userId": LIMITED_REF, "assignments": assignments,
            "expectedVersion": expected, "commandId": str(uuid.uuid4()),
        }}

    status, body = graphql(SET_STATUS, old_token, status_input("SUSPENDED", version))
    check("deny: setInstitutionalUserStatus as works administrator",
          code(body) == "FORBIDDEN", [status, body])
    suspend = status_input("SUSPENDED", version)
    reply = graphql(SET_STATUS, admin, suspend)
    changed = data(reply, "setInstitutionalUserStatus")
    check("identity suspend through GraphQL",
          bool(changed) and changed["status"] == "SUSPENDED", reply)
    row = account_row(LIMITED_REF)
    check("identity suspension is persisted in PostgreSQL",
          row == f"SUSPENDED|{version + 1}", row)
    again = data(graphql(SET_STATUS, admin, suspend), "setInstitutionalUserStatus")
    check("identity replay of the same command keeps the version",
          bool(again) and again["version"] == version + 1, again)
    status, body = graphql(IDENTITY_QUERY, old_token)
    check(
        "deny: suspended account with a token issued before",
        status == 401 or code(body) in ("UNAUTHENTICATED", "FORBIDDEN"),
        [status, body],
    )
    status, body = graphql(SET_STATUS, admin, status_input("ACTIVE", version))
    check("identity stale expectedVersion is a conflict", code(body) == "CONFLICT", [status, body])
    reply = graphql(SET_STATUS, admin, status_input("ACTIVE", version + 1))
    changed = data(reply, "setInstitutionalUserStatus")
    check("identity reactivate through GraphQL",
          bool(changed) and changed["status"] == "ACTIVE", reply)

    reply = graphql(ASSIGN_ROLES, admin, roles_input([], version + 2))
    changed = data(reply, "assignInstitutionalRoles")
    check("identity revoke all roles", bool(changed) and changed["roles"] == [], reply)
    status, body = graphql(AGES_QUERY, login(LIMITED))
    check("deny: ageThresholds without any role", code(body) == "FORBIDDEN", [status, body])
    reply = graphql(
        ASSIGN_ROLES, admin,
        roles_input([{"role": WORKS_ROLE, "scope": "GLOBAL"}], version + 3),
    )
    changed = data(reply, "assignInstitutionalRoles")
    check("identity restore the role",
          bool(changed) and [r["role"] for r in changed["roles"]] == [WORKS_ROLE], reply)
    row = account_row(LIMITED_REF)
    check("identity account is restored in PostgreSQL", row == f"ACTIVE|{version + 4}", row)

    status, body = graphql(LINK_USER, admin, {"input": {
        "issuer": target["issuer"], "staffSubject": f"e2e-{uuid.uuid4()}",
        "initialRole": WORKS_ROLE, "scope": "GLOBAL", "expectedVersion": 0,
        "commandId": str(uuid.uuid4()),
    }})
    check("deny: link of a subject the staff directory cannot verify",
          code(body) == "PRECONDITION_FAILED", [status, body])


def config_flow(admin: str, limited: str) -> None:
    latest = data(graphql(LATEST_QUERY, admin), "configuration")
    version = latest[0]["version"] if latest else 0
    if not version:
        status, body = graphql(AGES_QUERY, admin)
        check("config ageThresholds before any publication",
              code(body) == "NOT_FOUND", [status, body])

    def update(expected: int, ages: dict, effective: dt.datetime) -> dict:
        return {"input": {
            **ages, "expectedVersion": expected, "commandId": str(uuid.uuid4()),
            "effectiveFrom": effective.strftime("%Y-%m-%dT%H:%M:%S.%fZ"),
        }}

    effective = dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=5)
    status, body = graphql(UPDATE_AGES, limited, update(version, AGES, effective))
    check("deny: updateAgeThresholds as works administrator",
          code(body) == "FORBIDDEN", [status, body])
    status, body = graphql(UPDATE_AGES, admin, update(version, {**AGES, "voteAge": 121}, effective))
    check("deny: updateAgeThresholds out of bounds",
          code(body) == "VALIDATION_FAILED", [status, body])
    command = update(version, AGES, dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=5))
    reply = graphql(UPDATE_AGES, admin, command)
    published = data(reply, "updateAgeThresholds")
    check("config publish age thresholds through GraphQL",
          bool(published) and published["version"] == version + 1
          and published["status"] == "PUBLISHED", reply)
    again = data(graphql(UPDATE_AGES, admin, command), "updateAgeThresholds")
    check("config replay of the same command keeps the version",
          bool(again) and again["version"] == version + 1, again)
    status, body = graphql(UPDATE_AGES, admin, update(
        version, AGES, dt.datetime.now(dt.timezone.utc) + dt.timedelta(hours=1)))
    check("config stale expectedVersion is a conflict", code(body) == "CONFLICT", [status, body])
    time.sleep(6)
    for label, token in (("super administrator", admin), ("works administrator", limited)):
        reply = graphql(AGES_QUERY, token)
        ages = data(reply, "ageThresholds")
        check(f"config ageThresholds as {label}",
              ages == {**AGES, "ruleVersion": version + 1}, reply)
    rows = sql(
        "sumak_config",
        "SELECT count(*) FROM configuration_revision r JOIN configuration_parameter p "
        "ON p.id = r.parameter_id WHERE p.key = 'AGE_THRESHOLDS'",
    )
    check("config revisions are persisted in PostgreSQL", rows == str(version + 1), rows)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--report", type=Path, help="write a sanitized JSON report")
    arguments = parser.parse_args()
    steps = (
        ("gateway boundary", gateway_boundary),
        ("identity reads", lambda: identity_reads(login(SUPER_ADMIN), login(LIMITED))),
        ("config flow", lambda: config_flow(login(SUPER_ADMIN), login(LIMITED))),
        ("identity mutations", lambda: identity_mutations(login(SUPER_ADMIN))),
    )
    for name, step in steps:
        try:
            step()
        except Exception as failure:  # a broken step must not hide the remaining ones
            check(f"{name} completed", False, type(failure).__name__ + ": " + str(failure)[:200]
                  if isinstance(failure, (RuntimeError, KeyError)) else type(failure).__name__)
    summary = {s: sum(r["status"] == s for r in results) for s in ("PASS", "FAIL")}
    print(f"summary: {summary}")
    if arguments.report:
        arguments.report.parent.mkdir(parents=True, exist_ok=True)
        arguments.report.write_text(
            json.dumps({"summary": summary, "results": results}, indent=2) + "\n", encoding="utf-8"
        )
    return 1 if summary["FAIL"] or not summary["PASS"] else 0


if __name__ == "__main__":
    sys.exit(main())
