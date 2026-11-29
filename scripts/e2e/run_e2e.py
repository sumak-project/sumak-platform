#!/usr/bin/env python3
"""End-to-end gRPC regression suite for identity-svc and config-svc (DEV and QA only).

Requires a running bastion tunnel for the selected environment, Python 3.10+ and
either a ``grpcurl`` binary or Docker. Tokens and passwords are never printed or
written to the report. Without ``--mutate`` only reads and rejected commands run.
"""

from __future__ import annotations

import argparse
import base64
import datetime as dt
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

REPOSITORY = Path(__file__).resolve().parents[2]
PROTOS = REPOSITORY / "contracts/protobuf"
GRPCURL_IMAGE = (
    "fullstorydev/grpcurl@sha256:"
    "085e183ca334eb4e81ca81ee12cbb2b2737505d1d77f5e33dabc5d066593d998"
)
# PROD is deliberately absent. The offset is the leading digit of the tunnel ports.
ENVIRONMENTS = {"dev": 1, "qa": 2}
IDENTITY = ("identity/v1/identity_service.proto", "sumak.auth.v1.IdentityService", 9090)
CONFIG = ("config/v1/config_service.proto", "sumak.config.v1.ConfigService", 9091)
# Synthetic users declared in infra/k8s/<env>/sumak-<env>-realm.json.
ADMIN_USER = "demo-superadmin"
LIMITED_USER = "demo-works-admin"
LIMITED_SUBJECT = "00000000-0000-4000-8000-000000000002"
ROLE = "INSTITUTIONAL_ROLE_"
STATUS = "INSTITUTIONAL_USER_STATUS_"
AGES = ("registrationAge", "voteAge", "incidentAge")
FIRST_PUBLICATION = {"registrationAge": 16, "voteAge": 18, "incidentAge": 14}
RULE = "AGE_THRESHOLDS"
FAR_FUTURE = "2999-01-01T00:00:00Z"
# Default identity-svc clock skew is 30 seconds.
EXPIRY_MARGIN_SECONDS = 40


def stamp(moment: dt.datetime) -> str:
    return moment.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


def instant(text: str) -> dt.datetime:
    return dt.datetime.fromisoformat(text.replace("Z", "+00:00"))


def utcnow() -> dt.datetime:
    return dt.datetime.now(dt.timezone.utc)


def claims(token: str) -> dict:
    payload = token.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))


def tampered(token: str) -> str:
    header, payload, signature = token.split(".")
    index = len(signature) // 2
    swapped = "A" if signature[index] != "A" else "B"
    return ".".join((header, payload, signature[:index] + swapped + signature[index + 1 :]))


def parse_error(stderr: str) -> tuple[str, str]:
    """Return (code, message) from grpcurl's error output."""
    code, message = "Unknown", ""
    for line in stderr.splitlines():
        key, _, value = line.strip().partition(": ")
        if key == "Code" and code == "Unknown":
            code = value
        elif key == "Message" and not message:
            message = value
    return code, message


class Reply:
    def __init__(self, code: str, message: str, body: dict):
        self.code, self.message, self.body = code, message, body

    def summary(self) -> str:
        return self.code if self.code == "OK" else f"{self.code} {self.message}".strip()


class Environment:
    def __init__(self, name: str):
        self.name = name
        self.offset = ENVIRONMENTS[name] * 10000
        self._password: str | None = None

    def password(self) -> str:
        if self._password is None:
            override = os.environ.get(f"SUMAK_DEMO_PASSWORD_{self.name.upper()}")
            self._password = override or self._cluster_password()
        return self._password

    def kubectl(self, *arguments: str) -> str:
        binary = shutil.which("kubectl") or str(Path.home() / ".sumak/bin/kubectl")
        variables = dict(os.environ, AWS_REGION="us-east-1", AWS_PROFILE=f"sumak-{self.name}")
        variables["KUBECONFIG"] = str(Path.home() / f".sumak/kubeconfig-{self.name}")
        return subprocess.run(
            [binary, "-n", f"sumak-{self.name}", "--request-timeout=20s", *arguments],
            env=variables,
            check=True,
            capture_output=True,
            text=True,
        ).stdout

    def _cluster_password(self) -> str:
        encoded = self.kubectl(
            "get", "secret", "keycloak-secrets", "-o", "jsonpath={.data.DEMO_USER_PASSWORD}"
        )
        return base64.b64decode(encoded).decode()

    def login(self, user: str, kind: str = "access_token") -> str:
        form = {
            "grant_type": "password",
            "client_id": f"sumak-{self.name}-cli",
            "username": user,
            "password": self.password(),
        }
        if kind == "id_token":
            form["scope"] = "openid"
        url = (
            f"http://127.0.0.1:{self.offset + 8082}"
            f"/realms/sumak-{self.name}/protocol/openid-connect/token"
        )
        with urllib.request.urlopen(
            url, urllib.parse.urlencode(form).encode(), timeout=20
        ) as response:
            token = json.load(response)[kind]
        if not claims(token)["iss"].endswith(f"/realms/sumak-{self.name}"):
            raise SystemExit(f"port {self.offset + 8082} does not serve sumak-{self.name}")
        return token

    def call(self, service, method: str, request: dict, token: str | None) -> Reply:
        proto, name, port = service
        variables = dict(os.environ)
        headers = []
        if token is not None:
            # Expanded by grpcurl so the token never appears in a process argument.
            variables["SUMAK_AUTHORIZATION"] = f"Bearer {token}"
            headers = ["-expand-headers", "-H", "authorization: ${SUMAK_AUTHORIZATION}"]
        binary = os.environ.get("GRPCURL") or shutil.which("grpcurl")
        if binary:
            command, root = [binary], str(PROTOS)
        else:
            command = ["docker", "run", "--rm", "--network", "host"]
            command += ["-e", "SUMAK_AUTHORIZATION", "-v", f"{PROTOS}:/protos:ro", GRPCURL_IMAGE]
            root = "/protos"
        command += ["-plaintext", "-max-time", "20", *headers, "-import-path", root]
        command += ["-proto", proto, "-d", json.dumps(request)]
        command += [f"127.0.0.1:{self.offset + port}", f"{name}/{method}"]
        result = subprocess.run(
            command, env=variables, capture_output=True, text=True, timeout=60
        )
        if result.returncode == 0:
            return Reply("OK", "", json.loads(result.stdout or "{}"))
        code, message = parse_error(result.stderr)
        if code == "Unknown" and not message:
            lines = result.stderr.strip().splitlines()
            message = lines[-1][:200] if lines else f"exit {result.returncode}"
        return Reply(code, message, {})


class Suite:
    def __init__(self, environment: Environment):
        self.env = environment
        self.results: list[dict] = []
        self.mutations: list[dict] = []
        self._tokens: dict[str, str] = {}

    def token(self, user: str, fresh: bool = False) -> str:
        cached = self._tokens.get(user)
        if fresh or cached is None or claims(cached)["exp"] - time.time() < 90:
            cached = self._tokens[user] = self.env.login(user)
        return cached

    def record(self, case: str, status: str, detail: str = "") -> bool:
        self.results.append({"case": case, "status": status, "detail": detail})
        print(f"{status:8} [{self.env.name}] {case}: {detail}", flush=True)
        return status == "PASS"

    def expect(
        self, case, service, method, request, token, code="OK", message=None, check=None
    ) -> Reply:
        request = {"context": {"requestId": f"e2e-{uuid.uuid4()}"}, **request}
        reply = self.env.call(service, method, request, token)
        passed = reply.code == code and (message is None or reply.message == message)
        detail = f"expected {code} {message or ''}".rstrip() + f"; got {reply.summary()}"
        if passed and check is not None:
            try:
                passed = bool(check(reply.body))
            except (KeyError, IndexError, ValueError) as missing:
                passed = False
                detail += f"; response lacks {missing}"
            if not passed:
                detail += f"; unexpected body {json.dumps(reply.body)[:400]}"
        self.record(case, "PASS" if passed else "FAIL", detail)
        return reply

    def mutated(self, service: str, change: str, reply: Reply) -> None:
        if reply.code == "OK":
            self.mutations.append(
                {"at": stamp(utcnow()), "service": service, "change": change}
            )

    # ----- health and authentication -----------------------------------------

    def health(self) -> None:
        for service, port in (("identity-svc", 8080), ("config-svc", 8081)):
            for probe in ("live", "ready", "startup"):
                url = f"http://127.0.0.1:{self.env.offset + port}/health/{probe}"
                try:
                    with urllib.request.urlopen(url, timeout=15) as response:
                        body = json.load(response)
                        ok = response.status == 200 and body.get("status") == "UP"
                        detail = f"HTTP {response.status} {body.get('status')}"
                except (urllib.error.URLError, OSError, ValueError) as failure:
                    ok, detail = False, type(failure).__name__
                self.record(f"health {service} /health/{probe}", "PASS" if ok else "FAIL", detail)

    def rejected_tokens(self, label: str, token: str | None) -> None:
        probes = (
            ("identity MyAdminIdentity", IDENTITY, "MyAdminIdentity", {}),
            (
                "identity SetInstitutionalUserStatus",
                IDENTITY,
                "SetInstitutionalUserStatus",
                self.status_request(str(uuid.uuid4()), "SUSPENDED", 1),
            ),
            ("config AgeThresholds", CONFIG, "AgeThresholds", {}),
            (
                "config UpdateAgeThresholds",
                CONFIG,
                "UpdateAgeThresholds",
                self.update_request(1, {"voteAge": 18}, utcnow() + dt.timedelta(hours=1)),
            ),
        )
        for name, service, method, request in probes:
            self.expect(f"auth {label}: {name}", service, method, request, token, "Unauthenticated")

    def authentication(self, foreign: Environment | None) -> None:
        admin = self.token(ADMIN_USER)
        self.rejected_tokens("no token", None)
        self.rejected_tokens("malformed token", "not-a-token")
        self.rejected_tokens("altered signature", tampered(admin))
        self.rejected_tokens("ID token instead of access token", self.env.login(ADMIN_USER, "id_token"))
        if foreign is None:
            self.record(
                "auth token from another environment (QA-16)",
                "NOT_RUN",
                "no --foreign-env given",
            )
        else:
            self.rejected_tokens(f"{foreign.name} token (QA-16)", foreign.login(ADMIN_USER))

    # ----- identity ----------------------------------------------------------

    @staticmethod
    def status_request(user_id, status, version, command=None, reason="E2E_SYNTHETIC_TEST"):
        return {
            "userId": user_id,
            "status": STATUS + status,
            "reason": reason,
            "expectedVersion": str(version),
            "commandId": command or str(uuid.uuid4()),
        }

    @staticmethod
    def assign_request(user_id, assignments, version, command=None):
        return {
            "userId": user_id,
            "assignments": assignments,
            "expectedVersion": str(version),
            "commandId": command or str(uuid.uuid4()),
        }

    def link_request(self, subject, issuer, role="WORKS_AND_FINANCE_ADMINISTRATOR", version=0):
        return {
            "issuer": issuer,
            "staffSubject": subject,
            "initialRole": ROLE + role,
            "scope": "GLOBAL",
            "expectedVersion": str(version),
            "commandId": str(uuid.uuid4()),
        }

    def accounts(self) -> dict[str, dict]:
        reply = self.env.call(IDENTITY, "InstitutionalUsers", {"first": 100}, self.token(ADMIN_USER))
        return {user["staffSubject"]: user for user in reply.body.get("users", [])}

    def identity_queries(self) -> dict | None:
        admin = self.token(ADMIN_USER)
        limited = self.token(LIMITED_USER)
        self.expect(
            "identity MyAdminIdentity as super administrator",
            IDENTITY, "MyAdminIdentity", {}, admin,
            check=lambda body: ROLE + "SUPER_ADMINISTRATOR" in [r["role"] for r in body["roles"]],
        )
        page = self.expect(
            "identity InstitutionalUsers first page",
            IDENTITY, "InstitutionalUsers", {"first": 1}, admin,
            check=lambda body: len(body["users"]) == 1 and body["hasNextPage"],
        )
        cursor = page.body.get("endCursor", "")
        first = [user["accountRef"] for user in page.body.get("users", [])]
        self.expect(
            "identity InstitutionalUsers next page by cursor",
            IDENTITY, "InstitutionalUsers", {"first": 1, "cursor": cursor}, admin,
            check=lambda body: body["users"][0]["accountRef"] not in first,
        )
        self.expect(
            "identity InstitutionalUsers filtered by role and status",
            IDENTITY, "InstitutionalUsers",
            {"first": 10, "role": ROLE + "SUPER_ADMINISTRATOR", "status": STATUS + "ACTIVE"}, admin,
            check=lambda body: body["users"]
            and all(user["status"] == STATUS + "ACTIVE" for user in body["users"]),
        )
        for label, request in (
            ("first=0", {"first": 0}),
            ("first=101", {"first": 101}),
            ("malformed cursor", {"first": 1, "cursor": "%%%"}),
            ("cursor reused with other filter", {"first": 1, "cursor": cursor, "status": STATUS + "ACTIVE"}),
        ):
            self.expect(
                f"identity invalid query {label}",
                IDENTITY, "InstitutionalUsers", request, admin,
                "InvalidArgument", "INVALID_REQUEST",
            )
        target = self.accounts().get(LIMITED_SUBJECT)
        if target is None or target.get("status") != STATUS + "ACTIVE":
            self.record(
                "identity limited-role cases",
                "BLOCKED",
                f"synthetic account for {LIMITED_USER} is missing or not ACTIVE",
            )
            return None
        ref, version = target["accountRef"], int(target["version"])
        issuer = target["issuer"]
        self.expect(
            "identity MyAdminIdentity as works administrator",
            IDENTITY, "MyAdminIdentity", {}, limited,
            check=lambda body: body["accountRef"] == ref,
        )
        for method, request in (
            ("InstitutionalUsers", {"first": 10}),
            ("LinkInstitutionalUser", self.link_request(str(uuid.uuid4()), issuer)),
            ("AssignInstitutionalRoles", self.assign_request(ref, [], version)),
            ("SetInstitutionalUserStatus", self.status_request(ref, "SUSPENDED", version)),
        ):
            self.expect(
                f"identity missing role: {method}",
                IDENTITY, method, request, limited, "PermissionDenied", "AUTHORIZATION_DENIED",
            )
        link = "LinkInstitutionalUser"
        self.expect(
            "identity link already linked subject",
            IDENTITY, link, self.link_request(LIMITED_SUBJECT, issuer), admin,
            "AlreadyExists", "IDENTITY_ALREADY_LINKED",
        )
        self.expect(
            "identity link subject unknown to the staff directory",
            IDENTITY, link, self.link_request(f"e2e-{uuid.uuid4()}", issuer), admin,
            "FailedPrecondition", "SUBJECT_NOT_PROVISIONED",
        )
        for label, request in (
            ("expectedVersion=1", self.link_request("e2e-x", issuer, version=1)),
            ("citizen role", self.link_request("e2e-x", issuer, role="CITIZEN")),
            ("blank subject", self.link_request(" ", issuer)),
        ):
            self.expect(
                f"identity invalid link: {label}",
                IDENTITY, link, request, admin, "InvalidArgument", "INVALID_REQUEST",
            )
        self.record(
            "identity link success and link replay",
            "BLOCKED",
            "deployed StaffDirectory is UnavailableStaffDirectory; no new subject can be verified",
        )
        self.record(
            "identity wrong-scope denial",
            "NOT_RUN",
            "scope is not enforced: identity-svc README accepts any SUPER_ADMINISTRATOR scope",
        )
        status = "SetInstitutionalUserStatus"
        self.expect(
            "identity stale expectedVersion: SetInstitutionalUserStatus",
            IDENTITY, status, self.status_request(ref, "SUSPENDED", version + 100), admin,
            "Aborted", "VERSION_CONFLICT",
        )
        self.expect(
            "identity stale expectedVersion: AssignInstitutionalRoles",
            IDENTITY, "AssignInstitutionalRoles",
            self.assign_request(ref, [], version + 100), admin, "Aborted", "VERSION_CONFLICT",
        )
        self.expect(
            "identity invalid state: reactivate an active account",
            IDENTITY, status, self.status_request(ref, "ACTIVE", version), admin,
            "FailedPrecondition", "INVALID_STATE",
        )
        self.expect(
            "identity unknown account",
            IDENTITY, status, self.status_request(str(uuid.uuid4()), "SUSPENDED", 1), admin,
            "NotFound", "ACCOUNT_NOT_FOUND",
        )
        for label, request in (
            ("malformed user_id", self.status_request("abc", "SUSPENDED", version)),
            ("status PENDING", self.status_request(ref, "PENDING", version)),
            ("free-text reason", self.status_request(ref, "SUSPENDED", version, reason="not a code")),
            ("malformed command_id", self.status_request(ref, "SUSPENDED", version, command="1")),
        ):
            self.expect(
                f"identity invalid command: {label}",
                IDENTITY, status, request, admin, "InvalidArgument", "INVALID_REQUEST",
            )
        self.expect(
            "identity invalid scope",
            IDENTITY, "AssignInstitutionalRoles",
            self.assign_request(
                ref, [{"role": ROLE + "WORKS_AND_FINANCE_ADMINISTRATOR", "scope": "CITY"}], version
            ),
            admin, "InvalidArgument", "INVALID_REQUEST",
        )
        return target

    def identity_mutations(self, target: dict) -> None:
        ref, version = target["accountRef"], int(target["version"])
        baseline = [
            {"role": item["role"], "scope": item["scope"]} for item in target.get("roles", [])
        ]
        print(f"identity baseline: {ref} version {version} roles {baseline}", flush=True)
        try:
            self._identity_lifecycle(ref, version, baseline)
        finally:
            self._restore_identity(baseline)

    def _identity_lifecycle(self, ref: str, version: int, baseline: list) -> None:
        status, assign = "SetInstitutionalUserStatus", "AssignInstitutionalRoles"
        admin = lambda: self.token(ADMIN_USER)
        before = self.token(LIMITED_USER, fresh=True)

        suspend = self.status_request(ref, "SUSPENDED", version)
        suspended = lambda body: body["status"] == STATUS + "SUSPENDED" and int(
            body["version"]
        ) == version + 1
        reply = self.expect("identity suspend", IDENTITY, status, suspend, admin(), check=suspended)
        self.mutated("identity-svc", f"suspend {ref} from version {version}", reply)
        self.expect(
            "identity idempotent replay: suspend", IDENTITY, status, suspend, admin(),
            check=suspended,
        )
        self.record_version("identity replay did not advance the version", ref, version + 1)
        self.expect(
            "identity command_id reused with other payload: suspend",
            IDENTITY, status, {**suspend, "reason": "E2E_OTHER_REASON"}, admin(),
            "FailedPrecondition", "IDEMPOTENCY_CONFLICT",
        )
        self.expect(
            "identity suspended account: token issued before suspension",
            IDENTITY, "MyAdminIdentity", {}, before, "Unauthenticated",
        )
        self.expect(
            "config suspended account: token issued before suspension",
            CONFIG, "AgeThresholds", {}, before, "Unauthenticated",
        )
        self.expect(
            "identity suspended account: new login",
            IDENTITY, "MyAdminIdentity", {}, self.token(LIMITED_USER, fresh=True),
            "Unauthenticated",
        )
        self.expect(
            "identity invalid state: assign roles to a suspended account",
            IDENTITY, assign, self.assign_request(ref, baseline, version + 1), admin(),
            "FailedPrecondition", "INVALID_STATE",
        )
        reply = self.expect(
            "identity reactivate",
            IDENTITY, status, self.status_request(ref, "ACTIVE", version + 1), admin(),
            check=lambda body: body["status"] == STATUS + "ACTIVE"
            and int(body["version"]) == version + 2,
        )
        self.mutated("identity-svc", f"reactivate {ref}", reply)
        self.expect(
            "identity reactivated account: new login",
            IDENTITY, "MyAdminIdentity", {}, self.token(LIMITED_USER, fresh=True),
        )

        revoke = self.assign_request(ref, [], version + 2)
        revoked = lambda body: not body.get("roles") and int(body["version"]) == version + 3
        reply = self.expect(
            "identity revoke all roles", IDENTITY, assign, revoke, admin(), check=revoked
        )
        self.mutated("identity-svc", f"revoke roles of {ref}", reply)
        self.expect(
            "identity idempotent replay: assign roles", IDENTITY, assign, revoke, admin(),
            check=revoked,
        )
        self.expect(
            "identity command_id reused with other payload: assign roles",
            IDENTITY, assign, {**revoke, "assignments": baseline}, admin(),
            "FailedPrecondition", "IDEMPOTENCY_CONFLICT",
        )
        without = self.token(LIMITED_USER, fresh=True)
        self.expect(
            "identity revoked roles: MyAdminIdentity reports none",
            IDENTITY, "MyAdminIdentity", {}, without, check=lambda body: not body.get("roles"),
        )
        self.expect(
            "identity revoked roles: InstitutionalUsers",
            IDENTITY, "InstitutionalUsers", {"first": 1}, without,
            "PermissionDenied", "AUTHORIZATION_DENIED",
        )
        self.expect(
            "config revoked roles: read denied",
            CONFIG, "AgeThresholds", {}, without, "PermissionDenied", "AUTHORIZATION_DENIED",
        )
        reply = self.expect(
            "identity assign roles (restore baseline)",
            IDENTITY, assign, self.assign_request(ref, baseline, version + 3), admin(),
            check=lambda body: [r["role"] for r in body["roles"]]
            == [r["role"] for r in baseline],
        )
        self.mutated("identity-svc", f"restore roles of {ref}", reply)

    def record_version(self, case: str, ref: str, expected: int) -> None:
        actual = int(self.accounts().get(LIMITED_SUBJECT, {}).get("version", -1))
        self.record(
            case,
            "PASS" if actual == expected else "FAIL",
            f"expected version {expected} for {ref}; got {actual}",
        )

    def _restore_identity(self, baseline: list) -> None:
        current = self.accounts().get(LIMITED_SUBJECT, {})
        if current.get("status") == STATUS + "SUSPENDED":
            reply = self.env.call(
                IDENTITY, "SetInstitutionalUserStatus",
                self.status_request(current["accountRef"], "ACTIVE", current["version"]),
                self.token(ADMIN_USER),
            )
            self.mutated("identity-svc", "cleanup reactivate", reply)
            current = self.accounts().get(LIMITED_SUBJECT, {})
        roles = sorted((r["role"], r["scope"]) for r in current.get("roles", []))
        wanted = sorted((r["role"], r["scope"]) for r in baseline)
        if current and roles != wanted:
            reply = self.env.call(
                IDENTITY, "AssignInstitutionalRoles",
                self.assign_request(current["accountRef"], baseline, current["version"]),
                self.token(ADMIN_USER),
            )
            self.mutated("identity-svc", "cleanup restore roles", reply)
            current = self.accounts().get(LIMITED_SUBJECT, {})
        restored = current.get("status") == STATUS + "ACTIVE" and wanted == sorted(
            (r["role"], r["scope"]) for r in current.get("roles", [])
        )
        self.record(
            "identity synthetic account restored to baseline",
            "PASS" if restored else "FAIL",
            f"status {current.get('status')} version {current.get('version')}",
        )

    # ----- config ------------------------------------------------------------

    @staticmethod
    def update_request(version, ages, effective, command=None):
        return {
            **ages,
            "expectedVersion": str(version),
            "effectiveFrom": stamp(effective),
            "commandId": command or str(uuid.uuid4()),
        }

    def latest_rule(self) -> dict | None:
        reply = self.env.call(
            CONFIG, "Configuration", {"keys": [RULE], "asOf": FAR_FUTURE}, self.token(ADMIN_USER)
        )
        if reply.code != "OK":
            raise RuntimeError(f"cannot read the latest rule: {reply.summary()}")
        parameters = reply.body.get("parameters", [])
        return parameters[0] if parameters else None

    def config_queries(self) -> None:
        admin = self.token(ADMIN_USER)
        limited = self.token(LIMITED_USER, fresh=True)
        latest = self.latest_rule()
        version = int(latest["version"]) if latest else 0
        current = self.env.call(CONFIG, "AgeThresholds", {}, admin)
        for label, token in (("super administrator", admin), ("works administrator", limited)):
            if current.code == "OK":
                self.expect(
                    f"config AgeThresholds as {label}", CONFIG, "AgeThresholds", {}, token,
                    check=lambda body: all(body[age] > 0 for age in AGES),
                )
            else:
                self.expect(
                    f"config AgeThresholds as {label} with no published rule",
                    CONFIG, "AgeThresholds", {}, token, "NotFound", "AGE_THRESHOLDS_NOT_FOUND",
                )
        self.expect(
            "config Configuration query", CONFIG, "Configuration", {"keys": [RULE]}, admin
        )
        self.expect(
            "config unknown key returns no parameters",
            CONFIG, "Configuration", {"keys": ["E2E_UNKNOWN"]}, admin,
            check=lambda body: not body.get("parameters"),
        )
        past = "2000-01-01T00:00:00Z"
        self.expect(
            "config missing data: asOf before any publication",
            CONFIG, "AgeThresholds", {"asOf": past}, admin,
            "NotFound", "AGE_THRESHOLDS_NOT_FOUND",
        )
        self.expect(
            "config missing data: unknown rule",
            CONFIG, "GetEffectiveRule", {"ruleCode": "E2E_UNKNOWN", "asOf": past}, admin,
            "NotFound", "RULE_NOT_FOUND",
        )
        for label, request in (
            ("rule without asOf", {"ruleCode": RULE}),
            ("blank rule code", {"ruleCode": "", "asOf": past}),
        ):
            self.expect(
                f"config invalid query: {label}", CONFIG, "GetEffectiveRule", request, admin,
                "InvalidArgument", "INVALID_REQUEST",
            )
        self.expect(
            "config FeatureAvailability is not implemented",
            CONFIG, "FeatureAvailability", {}, admin, "Unimplemented", "NOT_IMPLEMENTED",
        )
        later = utcnow() + dt.timedelta(hours=1)
        update = "UpdateAgeThresholds"
        everything = dict(FIRST_PUBLICATION)
        self.expect(
            "config missing role: UpdateAgeThresholds", CONFIG, update,
            self.update_request(version, everything, later), limited,
            "PermissionDenied", "AUTHORIZATION_DENIED",
        )
        valid = self.update_request(version, everything, later)
        no_effective = {k: v for k, v in valid.items() if k != "effectiveFrom"}
        for label, request, reason in (
            ("no ages", self.update_request(version, {}, later), "INVALID_REQUEST"),
            ("malformed command_id", {**valid, "commandId": "1"}, "INVALID_REQUEST"),
            ("no effectiveFrom", no_effective, "INVALID_REQUEST"),
            ("negative expectedVersion", {**valid, "expectedVersion": "-1"}, "INVALID_REQUEST"),
            ("age below bounds", {**valid, "voteAge": 0}, "AGE_OUT_OF_BOUNDS"),
            ("age above bounds", {**valid, "voteAge": 121}, "AGE_OUT_OF_BOUNDS"),
            (
                "effectiveFrom in the past",
                self.update_request(version, everything, utcnow() - dt.timedelta(days=1)),
                "EFFECTIVE_FROM_IN_PAST",
            ),
            (
                "incomplete first publication",
                self.update_request(0, {"voteAge": 18}, later),
                "INCOMPLETE_FIRST_PUBLICATION",
            ),
        ):
            self.expect(
                f"config invalid update: {label}", CONFIG, update, request, admin,
                "InvalidArgument", reason,
            )
        self.expect(
            "config unknown future expectedVersion", CONFIG, update,
            self.update_request(version + 100, everything, later), admin,
            "Aborted", "VERSION_CONFLICT",
        )
        after = self.latest_rule()
        self.record(
            "config rejected commands published nothing",
            "PASS" if after == latest else "FAIL",
            f"latest version {version} before and {after['version'] if after else 0} after",
        )

    def publish(self, case: str, version: int, ages: dict, effective: dt.datetime) -> dict:
        request = self.update_request(version, ages, effective)
        reply = self.expect(
            case, CONFIG, "UpdateAgeThresholds", request, self.token(ADMIN_USER),
            check=lambda body: int(body["version"]) == version + 1
            and body["status"] == "CONFIGURATION_STATE_PUBLISHED",
        )
        self.mutated(
            "config-svc",
            f"publish {RULE} version {version + 1} {ages} effective {stamp(effective)}",
            reply,
        )
        if reply.code != "OK":
            raise RuntimeError(f"publication failed: {reply.summary()}")
        return request

    def expect_thresholds(self, case: str, at: dt.datetime, ages: dict, version: int) -> None:
        self.expect(
            case, CONFIG, "AgeThresholds", {"asOf": stamp(at)}, self.token(ADMIN_USER),
            check=lambda body: all(body[age] == ages[age] for age in AGES)
            and int(body["ruleVersion"]) == version,
        )

    def config_mutations(self) -> None:
        admin = lambda: self.token(ADMIN_USER)
        latest = self.latest_rule()
        soon = utcnow().replace(microsecond=0) + dt.timedelta(seconds=25)
        millisecond = dt.timedelta(milliseconds=1)
        if latest is None:
            version, baseline = 1, dict(FIRST_PUBLICATION)
            first = soon
            self.publish("config first publication", 0, baseline, first)
            self.expect(
                "config first publication is not effective before effectiveFrom",
                CONFIG, "AgeThresholds", {"asOf": stamp(first - millisecond)}, admin(),
                "NotFound", "AGE_THRESHOLDS_NOT_FOUND",
            )
            change_at = first + dt.timedelta(seconds=2)
        else:
            version, baseline = int(latest["version"]), json.loads(latest["value"])
            change_at = max(
                soon, instant(latest["effectiveFrom"]).replace(microsecond=0)
                + dt.timedelta(seconds=2),
            )
        restore_at = change_at + dt.timedelta(seconds=2)
        changed = {**baseline, "voteAge": baseline["voteAge"] + 1}
        request = self.publish(
            "config publish threshold change", version,
            {"voteAge": changed["voteAge"]}, change_at,
        )
        try:
            self.expect(
                "config idempotent replay: UpdateAgeThresholds",
                CONFIG, "UpdateAgeThresholds", request, admin(),
                check=lambda body: int(body["version"]) == version + 1,
            )
            self.expect(
                "config command_id reused with other payload",
                CONFIG, "UpdateAgeThresholds",
                {**request, "voteAge": changed["voteAge"] + 1}, admin(),
                "FailedPrecondition", "IDEMPOTENCY_CONFLICT",
            )
            self.expect(
                "config stale expectedVersion", CONFIG, "UpdateAgeThresholds",
                self.update_request(version, changed, change_at + dt.timedelta(hours=1)),
                admin(), "Aborted", "VERSION_CONFLICT",
            )
            self.expect_thresholds(
                "config asOf before effectiveFrom returns previous value",
                change_at - millisecond, baseline, version,
            )
            self.expect_thresholds(
                "config change applies from effectiveFrom", change_at, changed, version + 1
            )
            self.expect(
                "config GetEffectiveRule at effectiveFrom",
                CONFIG, "GetEffectiveRule", {"ruleCode": RULE, "asOf": stamp(change_at)}, admin(),
                check=lambda body: int(body["version"]) == version + 1
                and body["parameters"]["voteAge"] == changed["voteAge"],
            )
        finally:
            self.publish(
                "config publish restore of baseline values", version + 1, baseline, restore_at
            )
        self.expect_thresholds(
            "config restored values apply from their effectiveFrom",
            restore_at, baseline, version + 2,
        )
        self.expect_thresholds(
            "config superseded revision still answers its window",
            change_at, changed, version + 1,
        )

    # ----- runner ------------------------------------------------------------

    def step(self, name: str, action):
        try:
            return action()
        except Exception as failure:  # a broken step must not hide the remaining ones
            # Only the type and the suite's own messages: never command lines or tokens.
            detail = str(failure) if isinstance(failure, RuntimeError) else type(failure).__name__
            self.record(f"{name} completed", "FAIL", detail)
            return None

    def expired_token(self, token: str) -> None:
        remaining = claims(token)["exp"] + EXPIRY_MARGIN_SECONDS - time.time()
        if remaining > 0:
            print(f"waiting {int(remaining)}s for the first token to expire", flush=True)
            time.sleep(remaining)
        self.rejected_tokens("expired token", token)


def counts(results: list[dict]) -> dict[str, int]:
    return {
        status: sum(1 for item in results if item["status"] == status)
        for status in ("PASS", "FAIL", "BLOCKED", "NOT_RUN")
    }


def git_revision() -> str:
    result = subprocess.run(
        ["git", "rev-parse", "HEAD"], cwd=REPOSITORY, capture_output=True, text=True
    )
    return result.stdout.strip() or "unknown"


def deployed_images(environment: Environment) -> dict[str, str]:
    try:
        output = environment.kubectl(
            "get", "deploy", "identity-svc", "config-svc", "-o",
            r"jsonpath={range .items[*]}{.metadata.name}={.spec.template.spec.containers[0].image}{'\n'}{end}",
        )
    except (OSError, subprocess.CalledProcessError):
        return {}
    return dict(line.split("=", 1) for line in output.splitlines() if "=" in line)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--env", required=True, choices=sorted(ENVIRONMENTS))
    parser.add_argument(
        "--mutate",
        action="store_true",
        help="also change synthetic records (works-admin account, age thresholds)",
    )
    parser.add_argument(
        "--foreign-env",
        choices=sorted(ENVIRONMENTS),
        help="another tunnelled environment whose token must be rejected",
    )
    parser.add_argument(
        "--expired", action="store_true", help="wait about 6 minutes and test an expired token"
    )
    parser.add_argument("--report", type=Path, help="write a sanitized JSON report")
    arguments = parser.parse_args(argv)
    if arguments.foreign_env == arguments.env:
        parser.error("--foreign-env must differ from --env")

    environment = Environment(arguments.env)
    suite = Suite(environment)
    started = utcnow()
    try:
        first_token = suite.token(ADMIN_USER)
    except (OSError, KeyError, subprocess.CalledProcessError) as failure:
        print(
            f"BLOCKED: cannot log in to {arguments.env} ({type(failure).__name__}). "
            f"Is ~/.sumak/tunnel.sh {arguments.env} running with a valid AWS session?",
            file=sys.stderr,
        )
        return 2
    foreign = Environment(arguments.foreign_env) if arguments.foreign_env else None

    suite.step("health", suite.health)
    suite.step("authentication", lambda: suite.authentication(foreign))
    target = suite.step("identity queries", suite.identity_queries)
    suite.step("config queries", suite.config_queries)
    if arguments.mutate:
        if target:
            suite.step("identity mutations", lambda: suite.identity_mutations(target))
        suite.step("config mutations", suite.config_mutations)
    else:
        suite.record("mutating flows", "NOT_RUN", "run with --mutate")
    if arguments.expired:
        suite.step("expired token", lambda: suite.expired_token(first_token))
    else:
        suite.record("auth expired token", "NOT_RUN", "run with --expired")

    summary = counts(suite.results)
    print(f"summary [{arguments.env}]: {summary}")
    if arguments.report:
        report = {
            "environment": arguments.env,
            "suiteRevision": git_revision(),
            "startedAt": stamp(started),
            "finishedAt": stamp(utcnow()),
            "arguments": sys.argv[1:] if argv is None else argv,
            "images": deployed_images(environment),
            "summary": summary,
            "mutations": suite.mutations,
            "results": suite.results,
        }
        arguments.report.parent.mkdir(parents=True, exist_ok=True)
        arguments.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return 1 if summary["FAIL"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
