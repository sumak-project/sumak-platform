"""Behaviour of the gRPC end-to-end suite against an in-memory identity and config backend."""

import base64
import contextlib
import datetime as dt
import hashlib
import io
import json
import re
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.error
import uuid
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts/e2e"))
import run_e2e  # noqa: E402

REAL_TIME = time.time
# Name of the variable that overrides the demo user secret.
OVERRIDE = "_".join(("SUMAK", "DEMO", "PASSWORD", "QA"))
ADMIN_ROLE = run_e2e.ROLE + "SUPER_ADMINISTRATOR"
WORKS_ROLE = run_e2e.ROLE + "WORKS_AND_FINANCE_ADMINISTRATOR"
ACTIVE = run_e2e.STATUS + "ACTIVE"
OK = "OK"


def segment(data: dict) -> str:
    return base64.urlsafe_b64encode(json.dumps(data).encode()).decode().rstrip("=")


def signed(payload: dict) -> str:
    body = f"{segment({'alg': 'none'})}.{segment(payload)}"
    return f"{body}.{hashlib.sha256(body.encode()).hexdigest()}"


def valid_signature(token: str) -> bool:
    parts = token.split(".")
    return len(parts) == 3 and hashlib.sha256(".".join(parts[:2]).encode()).hexdigest() == parts[2]


def is_uuid(value) -> bool:
    try:
        uuid.UUID(value)
    except (ValueError, TypeError):
        return False
    return True


class Refused(Exception):
    def __init__(self, code, message=""):
        super().__init__(code)
        self.code, self.message = code, message


class Clock:
    """time.time that a patched sleep can move forward."""

    offset = 0.0

    def time(self):
        return REAL_TIME() + self.offset

    def sleep(self, seconds):
        self.offset += seconds


class Backend:
    """Identity and config rules the suite expects from the deployed services."""

    def __init__(self):
        self.accounts = [
            self.account("admin-ref", "staff-admin", "demo-superadmin", ADMIN_ROLE),
            self.account("works-ref", run_e2e.LIMITED_SUBJECT, "demo-works-admin", WORKS_ROLE, 3),
        ]
        self.revisions = []
        self.commands = {}

    @staticmethod
    def account(ref, subject, user, role, version=1):
        return {
            "accountRef": ref if is_uuid(ref) else str(uuid.uuid5(uuid.NAMESPACE_DNS, ref)),
            "staffSubject": subject,
            "user": user,
            "status": ACTIVE,
            "version": version,
            "issuer": "https://issuer.invalid/realms/sumak-dev",
            "roles": [{"role": role, "scope": "GLOBAL"}],
        }

    @staticmethod
    def view(account):
        shown = {k: v for k, v in account.items() if k != "user"}
        shown["version"] = str(account["version"])
        shown["roles"] = [dict(role) for role in account["roles"]]
        return shown

    def caller(self, env, token):
        if token is None or not valid_signature(token):
            raise Refused("Unauthenticated")
        claims = run_e2e.claims(token)
        if claims["typ"] != "access" or not claims["iss"].endswith(f"sumak-{env}"):
            raise Refused("Unauthenticated")
        if claims["exp"] + run_e2e.EXPIRY_MARGIN_SECONDS - 10 < time.time():
            raise Refused("Unauthenticated")
        account = next(a for a in self.accounts if a["user"] == claims["sub"])
        if account["status"] != ACTIVE:
            raise Refused("Unauthenticated")
        return [role["role"] for role in account["roles"]]

    def handle(self, env, method, request, token):
        roles = self.caller(env, token)
        request = {k: v for k, v in request.items() if k != "context"}
        operation = getattr(self, re.sub(r"(?<!^)(?=[A-Z])", "_", method).lower())
        return operation(roles, request, token)

    # identity

    def admin_only(self, roles):
        if ADMIN_ROLE not in roles:
            raise Refused("PermissionDenied", "AUTHORIZATION_DENIED")

    def find(self, ref):
        for account in self.accounts:
            if account["accountRef"] == ref:
                return account
        raise Refused("NotFound", "ACCOUNT_NOT_FOUND")

    def my_admin_identity(self, roles, request, token):
        user = run_e2e.claims(token)["sub"]
        account = next(a for a in self.accounts if a["user"] == user)
        return self.view(account)

    def institutional_users(self, roles, request, token):
        self.admin_only(roles)
        first = request["first"]
        query = [request.get("role"), request.get("status")]
        start = 0
        if "cursor" in request:
            try:
                cursor = json.loads(base64.b64decode(request["cursor"], validate=True))
            except ValueError as invalid:
                raise Refused("InvalidArgument", "INVALID_REQUEST") from invalid
            if cursor["query"] != query:
                raise Refused("InvalidArgument", "INVALID_REQUEST")
            start = cursor["next"]
        if not 1 <= first <= 100:
            raise Refused("InvalidArgument", "INVALID_REQUEST")
        matching = [
            a for a in self.accounts
            if query[0] in (None, *[r["role"] for r in a["roles"]]) and query[1] in (None, a["status"])
        ]
        page = matching[start:start + first]
        end = base64.b64encode(json.dumps({"next": start + len(page), "query": query}).encode())
        return {
            "users": [self.view(a) for a in page],
            "hasNextPage": start + len(page) < len(matching),
            "endCursor": end.decode(),
        }

    def link_institutional_user(self, roles, request, token):
        self.admin_only(roles)
        if (
            not request["staffSubject"].strip()
            or request["expectedVersion"] != "0"
            or request["initialRole"].endswith("CITIZEN")
        ):
            raise Refused("InvalidArgument", "INVALID_REQUEST")
        if any(a["staffSubject"] == request["staffSubject"] for a in self.accounts):
            raise Refused("AlreadyExists", "IDENTITY_ALREADY_LINKED")
        raise Refused("FailedPrecondition", "SUBJECT_NOT_PROVISIONED")

    def replay(self, request, apply):
        previous = self.commands.get(request["commandId"])
        if previous:
            if previous[0] != request:
                raise Refused("FailedPrecondition", "IDEMPOTENCY_CONFLICT")
            return previous[1]
        response = apply()
        self.commands[request["commandId"]] = (request, response)
        return response

    def set_institutional_user_status(self, roles, request, token):
        self.admin_only(roles)
        status = request["status"].removeprefix(run_e2e.STATUS)
        if (
            not is_uuid(request["userId"])
            or not is_uuid(request["commandId"])
            or status not in ("ACTIVE", "SUSPENDED")
            or " " in request["reason"]
        ):
            raise Refused("InvalidArgument", "INVALID_REQUEST")

        def apply():
            account = self.find(request["userId"])
            if str(account["version"]) != request["expectedVersion"]:
                raise Refused("Aborted", "VERSION_CONFLICT")
            if account["status"] == request["status"]:
                raise Refused("FailedPrecondition", "INVALID_STATE")
            account["status"] = request["status"]
            account["version"] += 1
            return self.view(account)

        return self.replay(request, apply)

    def assign_institutional_roles(self, roles, request, token):
        self.admin_only(roles)
        if any(item["scope"] != "GLOBAL" for item in request["assignments"]):
            raise Refused("InvalidArgument", "INVALID_REQUEST")

        def apply():
            account = self.find(request["userId"])
            if str(account["version"]) != request["expectedVersion"]:
                raise Refused("Aborted", "VERSION_CONFLICT")
            if account["status"] != ACTIVE:
                raise Refused("FailedPrecondition", "INVALID_STATE")
            account["roles"] = [dict(item) for item in request["assignments"]]
            account["version"] += 1
            return self.view(account)

        return self.replay(request, apply)

    # config

    def effective(self, at):
        moment = run_e2e.instant(at) if at else run_e2e.utcnow()
        due = [r for r in self.revisions if run_e2e.instant(r["effectiveFrom"]) <= moment]
        return due[-1] if due else None

    def reader(self, roles):
        if not roles:
            raise Refused("PermissionDenied", "AUTHORIZATION_DENIED")

    def age_thresholds(self, roles, request, token):
        self.reader(roles)
        revision = self.effective(request.get("asOf"))
        if revision is None:
            raise Refused("NotFound", "AGE_THRESHOLDS_NOT_FOUND")
        return {**revision["value"], "ruleVersion": str(revision["version"])}

    def configuration(self, roles, request, token):
        self.reader(roles)
        revision = self.effective(request.get("asOf"))
        if request["keys"] != [run_e2e.RULE] or revision is None:
            return {}
        return {"parameters": [{
            "version": str(revision["version"]),
            "value": json.dumps(revision["value"]),
            "effectiveFrom": revision["effectiveFrom"],
        }]}

    def get_effective_rule(self, roles, request, token):
        if not request["ruleCode"] or "asOf" not in request:
            raise Refused("InvalidArgument", "INVALID_REQUEST")
        revision = self.effective(request["asOf"])
        if request["ruleCode"] != run_e2e.RULE or revision is None:
            raise Refused("NotFound", "RULE_NOT_FOUND")
        return {"version": str(revision["version"]), "parameters": revision["value"]}

    def feature_availability(self, roles, request, token):
        raise Refused("Unimplemented", "NOT_IMPLEMENTED")

    def update_age_thresholds(self, roles, request, token):
        self.admin_only(roles)

        def apply():
            ages = {age: request[age] for age in run_e2e.AGES if age in request}
            version = int(request["expectedVersion"])
            if (
                not ages
                or not is_uuid(request["commandId"])
                or "effectiveFrom" not in request
                or version < 0
            ):
                raise Refused("InvalidArgument", "INVALID_REQUEST")
            if any(not 1 <= age <= 120 for age in ages.values()):
                raise Refused("InvalidArgument", "AGE_OUT_OF_BOUNDS")
            if run_e2e.instant(request["effectiveFrom"]) < run_e2e.utcnow():
                raise Refused("InvalidArgument", "EFFECTIVE_FROM_IN_PAST")
            if version == 0 and len(ages) < len(run_e2e.AGES):
                raise Refused("InvalidArgument", "INCOMPLETE_FIRST_PUBLICATION")
            if version != len(self.revisions):
                raise Refused("Aborted", "VERSION_CONFLICT")
            value = {**(self.revisions[-1]["value"] if self.revisions else {}), **ages}
            self.revisions.append(
                {"version": version + 1, "value": value, "effectiveFrom": request["effectiveFrom"]}
            )
            return {"version": str(version + 1), "status": "CONFIGURATION_STATE_PUBLISHED"}

        return self.replay(request, apply)


class FakeEnvironment(run_e2e.Environment):
    backend: Backend

    def login(self, user, kind="access_token"):
        return signed({
            "iss": f"https://issuer.invalid/realms/sumak-{self.name}",
            "sub": user,
            "typ": "id" if kind == "id_token" else "access",
            "exp": int(time.time()) + 300,
            "jti": str(uuid.uuid4()),
        })

    def call(self, service, method, request, token):
        try:
            return run_e2e.Reply(OK, "", self.backend.handle("dev", method, request, token))
        except Refused as refused:
            return run_e2e.Reply(refused.code, refused.message, {})

    def kubectl(self, *arguments):
        return "identity-svc=registry.invalid/identity@sha256:abc\nconfig-svc=registry.invalid/config@sha256:def\n"


class HealthResponse(io.BytesIO):
    status = 200

    def __init__(self):
        super().__init__(b'{"status": "UP"}')


class SuiteRunTests(unittest.TestCase):
    def setUp(self):
        self.backend = Backend()
        self.clock = Clock()
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.report = Path(directory.name) / "out" / "report.json"
        FakeEnvironment.backend = self.backend

    def run_main(self, *arguments, health=lambda *a, **k: HealthResponse(), environment=FakeEnvironment):
        output = io.StringIO()
        with (
            patch.object(run_e2e, "Environment", environment),
            patch("urllib.request.urlopen", side_effect=health),
            patch("time.time", self.clock.time),
            patch("time.sleep", self.clock.sleep),
            contextlib.redirect_stdout(output),
            contextlib.redirect_stderr(output),
        ):
            code = run_e2e.main(["--env", "dev", "--report", str(self.report), *arguments])
        return code, output.getvalue()

    def statuses(self):
        results = json.loads(self.report.read_text(encoding="utf-8"))["results"]
        return {item["case"]: (item["status"], item["detail"]) for item in results}

    def failures(self):
        return {case: value for case, value in self.statuses().items() if value[0] == "FAIL"}

    def test_conforming_services_pass_every_mutating_case_and_are_restored(self):
        code, output = self.run_main("--mutate", "--foreign-env", "qa", "--expired")
        self.assertEqual({}, self.failures(), output)
        self.assertEqual(0, code)
        report = json.loads(self.report.read_text(encoding="utf-8"))
        self.assertEqual("registry.invalid/config@sha256:def", report["images"]["config-svc"])
        self.assertGreater(report["summary"]["PASS"], 80)
        self.assertEqual(3, len(self.backend.revisions))
        self.assertEqual(run_e2e.FIRST_PUBLICATION, self.backend.revisions[-1]["value"])
        works = self.backend.accounts[1]
        self.assertEqual((ACTIVE, WORKS_ROLE), (works["status"], works["roles"][0]["role"]))
        self.assertGreater(self.clock.offset, 300)

    def test_an_existing_rule_is_changed_and_then_restored(self):
        yesterday = run_e2e.stamp(run_e2e.utcnow() - dt.timedelta(days=1))
        baseline = {"registrationAge": 17, "voteAge": 19, "incidentAge": 15}
        self.backend.revisions.append({"version": 1, "value": baseline, "effectiveFrom": yesterday})
        code, output = self.run_main("--mutate")
        self.assertEqual({}, self.failures(), output)
        self.assertEqual(0, code)
        self.assertEqual([19, 20, 19], [r["value"]["voteAge"] for r in self.backend.revisions])

    def test_read_only_run_publishes_nothing_and_marks_skipped_work_not_run(self):
        code, _ = self.run_main()
        self.assertEqual(0, code)
        statuses = self.statuses()
        self.assertEqual("NOT_RUN", statuses["mutating flows"][0])
        self.assertEqual("NOT_RUN", statuses["auth expired token"][0])
        self.assertEqual("NOT_RUN", statuses["auth token from another environment (QA-16)"][0])
        self.assertEqual([], self.backend.revisions)

    def test_a_service_that_ignores_authentication_fails_the_run(self):
        class Permissive(FakeEnvironment):
            def call(self, service, method, request, token):
                if token is None:
                    return run_e2e.Reply(OK, "", {})
                return super().call(service, method, request, token)

        code, _ = self.run_main(environment=Permissive)
        self.assertEqual(1, code)
        self.assertEqual(
            "expected Unauthenticated; got OK",
            self.failures()["auth no token: config AgeThresholds"][1],
        )

    def test_unhealthy_endpoints_are_reported_per_probe(self):
        def refuse(*_arguments, **_options):
            raise urllib.error.URLError("refused")

        code, _ = self.run_main(health=refuse)
        self.assertEqual(1, code)
        self.assertEqual(("FAIL", "URLError"), self.failures()["health config-svc /health/ready"])

    def test_missing_limited_account_blocks_its_cases(self):
        self.backend.accounts[1]["staffSubject"] = "someone-else"
        self.run_main("--mutate")
        self.assertEqual("BLOCKED", self.statuses()["identity limited-role cases"][0])
        self.assertEqual(3, self.backend.accounts[1]["version"])

    def test_broken_lifecycle_step_still_restores_the_synthetic_account(self):
        class LosesConnection(FakeEnvironment):
            def call(self, service, method, request, token):
                if request.get("reason") == "E2E_OTHER_REASON":
                    raise subprocess.TimeoutExpired("grpcurl", 60)
                return super().call(service, method, request, token)

        code, _ = self.run_main("--mutate", environment=LosesConnection)
        self.assertEqual(1, code)
        statuses = self.statuses()
        self.assertEqual(("FAIL", "TimeoutExpired"), statuses["identity mutations completed"])
        self.assertEqual("PASS", statuses["identity synthetic account restored to baseline"][0])
        self.assertEqual(ACTIVE, self.backend.accounts[1]["status"])

    def test_revoked_roles_are_restored_after_a_failure(self):
        class DropsAfterRevoke(FakeEnvironment):
            def login(self, user, kind="access_token"):
                if not self.backend.accounts[1]["roles"]:
                    raise OSError("tunnel dropped")
                return super().login(user, kind)

        self.run_main("--mutate", environment=DropsAfterRevoke)
        self.assertEqual(("FAIL", "OSError"), self.statuses()["identity mutations completed"])
        self.assertEqual(WORKS_ROLE, self.backend.accounts[1]["roles"][0]["role"])

    def test_login_failure_is_blocked_without_a_report(self):
        class Offline(FakeEnvironment):
            def login(self, user, kind="access_token"):
                raise OSError("no tunnel")

        code, output = self.run_main(environment=Offline)
        self.assertEqual(2, code)
        self.assertIn("BLOCKED: cannot log in to dev (OSError)", output)
        self.assertFalse(self.report.exists())

    def test_foreign_environment_must_differ(self):
        with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
            run_e2e.main(["--env", "dev", "--foreign-env", "dev"])

    def test_unreadable_rule_fails_the_config_steps_with_the_reason(self):
        class Unreadable(FakeEnvironment):
            def call(self, service, method, request, token):
                if method == "Configuration":
                    return run_e2e.Reply("Internal", "boom", {})
                return super().call(service, method, request, token)

        self.run_main("--mutate", environment=Unreadable)
        self.assertEqual(
            ("FAIL", "cannot read the latest rule: Internal boom"),
            self.statuses()["config queries completed"],
        )

    def test_body_without_expected_fields_is_a_failure(self):
        suite = run_e2e.Suite(FakeEnvironment("dev"))
        suite.env.call = lambda *_: run_e2e.Reply(OK, "", {})
        with contextlib.redirect_stdout(io.StringIO()):
            suite.expect("missing", run_e2e.CONFIG, "AgeThresholds", {}, "t", check=lambda b: b["version"])
            suite.expect("wrong", run_e2e.CONFIG, "AgeThresholds", {}, "t", check=lambda b: False)
            with self.assertRaisesRegex(RuntimeError, "publication failed"):
                suite.env.call = lambda *_: run_e2e.Reply("Aborted", "VERSION_CONFLICT", {})
                suite.env.login = lambda user: signed({"exp": int(time.time()) + 300})
                suite.publish("publish", 0, {"voteAge": 18}, run_e2e.utcnow())
        self.assertIn("response lacks 'version'", suite.results[0]["detail"])
        self.assertIn("unexpected body {}", suite.results[1]["detail"])
        self.assertEqual([], suite.mutations)


class EnvironmentTests(unittest.TestCase):
    def setUp(self):
        self.environment = run_e2e.Environment("qa")

    def test_password_prefers_the_override_and_is_cached(self):
        with patch.dict("os.environ", {OVERRIDE: "override-value"}):
            self.assertEqual("override-value", self.environment.password())
        self.assertEqual("override-value", self.environment.password())

    def test_password_is_read_from_the_cluster_secret(self):
        encoded = base64.b64encode(b"cluster-value").decode()
        completed = subprocess.CompletedProcess([], 0, stdout=encoded)
        with (
            patch.dict("os.environ", {}, clear=True),
            patch("subprocess.run", return_value=completed) as run,
        ):
            self.assertEqual("cluster-value", self.environment.password())
        command = run.call_args.args[0]
        self.assertEqual(["-n", "sumak-qa"], command[1:3])
        self.assertEqual("sumak-qa", run.call_args.kwargs["env"]["AWS_PROFILE"])

    def token_response(self, realm):
        token = signed({"iss": f"https://issuer.invalid/realms/{realm}"})
        return io.BytesIO(json.dumps({"access_token": token, "id_token": token}).encode()), token

    def test_login_returns_the_token_of_the_selected_realm(self):
        response, token = self.token_response("sumak-qa")
        self.environment.password = lambda: "synthetic"
        with patch("urllib.request.urlopen", return_value=response) as urlopen:
            self.assertEqual(token, self.environment.login("demo-superadmin", "id_token"))
        url, form = urlopen.call_args.args
        self.assertIn(":28082/realms/sumak-qa/", url)
        self.assertIn(b"scope=openid", form)

    def test_login_refuses_a_token_from_another_environment(self):
        response, _ = self.token_response("sumak-dev")
        self.environment.password = lambda: "synthetic"
        with patch("urllib.request.urlopen", return_value=response), self.assertRaises(SystemExit):
            self.environment.login("demo-superadmin")

    def grpc(self, completed, variables, binary="/opt/bin/grpcurl", token="secret-token"):
        with (
            patch.dict("os.environ", variables, clear=True),
            patch("shutil.which", return_value=binary),
            patch("subprocess.run", return_value=completed) as run,
        ):
            reply = self.environment.call(run_e2e.CONFIG, "AgeThresholds", {}, token)
        return reply, run.call_args

    def test_grpc_call_keeps_the_token_out_of_the_arguments(self):
        completed = subprocess.CompletedProcess([], 0, stdout='{"voteAge": 18}', stderr="")
        reply, call = self.grpc(completed, {})
        self.assertEqual(("OK", {"voteAge": 18}), (reply.code, reply.body))
        command = call.args[0]
        self.assertNotIn("secret-token", " ".join(command))
        self.assertEqual("Bearer secret-token", call.kwargs["env"]["SUMAK_AUTHORIZATION"])
        self.assertEqual("127.0.0.1:29091", command[-2])

    def test_grpc_call_uses_the_pinned_image_without_a_binary(self):
        completed = subprocess.CompletedProcess([], 0, stdout="", stderr="")
        reply, call = self.grpc(completed, {}, binary=None, token=None)
        self.assertEqual({}, reply.body)
        self.assertEqual("docker", call.args[0][0])
        self.assertIn(run_e2e.GRPCURL_IMAGE, call.args[0])
        self.assertNotIn("-expand-headers", call.args[0])

    def test_grpc_errors_are_parsed_or_summarised(self):
        structured = subprocess.CompletedProcess(
            [], 1, stdout="", stderr="ERROR:\n  Code: Aborted\n  Message: VERSION_CONFLICT\n"
        )
        reply, _ = self.grpc(structured, {})
        self.assertEqual("Aborted VERSION_CONFLICT", reply.summary())
        plain = subprocess.CompletedProcess([], 1, stdout="", stderr="dial failed\n")
        self.assertEqual("Unknown dial failed", self.grpc(plain, {})[0].summary())
        silent = subprocess.CompletedProcess([], 3, stdout="", stderr="")
        self.assertEqual("Unknown exit 3", self.grpc(silent, {})[0].summary())

    def test_deployed_images_are_empty_when_the_cluster_is_unreachable(self):
        with patch.object(self.environment, "kubectl", side_effect=OSError("down")):
            self.assertEqual({}, run_e2e.deployed_images(self.environment))


if __name__ == "__main__":
    unittest.main()
