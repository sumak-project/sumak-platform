#!/usr/bin/env python3
"""`sumak up <qa|prod>` (SCRUM-292): bring a whole environment up from an empty account; stdlib only.

Phases (fixed order): check, infra, images, database, deploy, admin, smoke, verify, notify. The orchestrator (`run_up`) only
sequences callables and keeps `.sumak/state-<env>.json`; the real phase bodies are built by cli.py (check/infra/images/
database/deploy) and by this module (`run_admin`, `run_smoke`, `notify_phase`) and by verify.py (`run_verify_phase`). A failed phase records nothing, stops the
run, and prints the exact resume command. Expired AWS credentials get an actionable message and the state is kept.

`admin` creates the first administrator idempotently: password generated once and stored ONLY in Secrets Manager
(`sumak/<env>/admin-bootstrap`); the Keycloak user is created with `kubectl exec -i ... kcadm.sh create users -f -` and
the identity-svc rows (identity_account + role_assignment SUPER_ADMINISTRATOR) are inserted like
infra/k8s/qa/seed_demo_superadmin.sql. Passwords only travel through stdin; never argv, logs, state or disk.

`notify` is a replaceable hook: `register_notify_hook(fn)` (SCRUM-291 plugs n8n/Telegram in without editing run_up).
"""
from __future__ import annotations

import http.client
import json
import logging
import os
import re
import secrets as _secrets
import socket
import ssl
import sys
import time
import urllib.parse
import uuid
from datetime import datetime, timezone
from typing import Any, Callable, Dict, List, Mapping, Optional, Sequence

import access
from access import AccessError, Result, _log
from db_bootstrap import BootstrapError, psql_argv, read_master

PROG = "sumak"
PHASES = ("check", "infra", "images", "database", "deploy", "admin", "smoke", "verify", "notify")
SUPPORTED_ENVIRONMENTS = ("qa", "prod")
ADMIN_USERNAME = "sumak-admin"
EXPIRED_RE = re.compile(r"ExpiredToken|RequestExpired|token[^.\n]{0,40}expired|credentials?[^.\n]{0,20}expired", re.I)
SMOKE_PATH = "/health/ready"


class UpError(Exception):
    """Fatal `up` error."""


class PhaseFailed(Exception):
    """A phase failed; the message is already redacted."""


def state_path(repo_root: str, environment: str) -> str:
    return os.path.join(repo_root, ".sumak", "state-" + environment + ".json")


def load_state(path: str) -> Dict[str, Any]:
    try:
        with open(path, "r", encoding="utf-8") as fh:
            data = json.load(fh)
        if isinstance(data, dict) and isinstance(data.get("phases"), dict):
            return data
    except (OSError, ValueError):
        pass
    return {"phases": {}}


def save_state(path: str, environment: str, state: Dict[str, Any]) -> None:
    os.makedirs(os.path.dirname(path), mode=0o700, exist_ok=True)
    state["environment"] = environment
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as fh:
        json.dump(state, fh, indent=2, sort_keys=True)
        fh.write("\n")
    os.replace(tmp, path)


def is_expired_credentials(text: str) -> bool:
    return bool(EXPIRED_RE.search(text or ""))


def select_phases(state: Mapping[str, Any], from_phase: Optional[str], only: Optional[str]) -> List[str]:
    """Phases to run (in order) and, for --from, the ones whose records must be forgotten."""
    for p in (from_phase, only):
        if p is not None and p not in PHASES:
            raise UpError("unknown phase: " + str(p) + " (phases: " + ", ".join(PHASES) + ")")
    if from_phase and only:
        raise UpError("--from and --only are mutually exclusive")
    if only:
        return [only]
    if from_phase:
        return list(PHASES[PHASES.index(from_phase):])
    return [p for p in PHASES if p not in state.get("phases", {})]


def run_up(environment: str, phases: Mapping[str, Callable[[], Any]], repo_root: str, *, from_phase: Optional[str] = None,
           only: Optional[str] = None, dry_run: bool = False, commit: str = "unknown",
           emit: Callable[[str], None] = print, err: Callable[[str], None] = None, redact: Callable[[str], str] = lambda s: s,
           clock: Callable[[], str] = None) -> int:
    access.setup_logging()
    err = err or (lambda m: print(m, file=sys.stderr))
    clock = clock or (lambda: datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"))
    if environment not in SUPPORTED_ENVIRONMENTS:
        raise UpError("up supports only " + "/".join(SUPPORTED_ENVIRONMENTS) + " (dev is brought up locally)")
    path = state_path(repo_root, environment)
    state = load_state(path)
    todo = select_phases(state, from_phase, only)
    _log(logging.INFO, "up", "start", environment=environment, phases=",".join(todo), dry_run=dry_run)
    if dry_run:
        for p in PHASES:
            if p in todo:
                status = "RUN"
            elif p in state["phases"]:
                status = "SKIP (done " + state["phases"][p].get("completed_at", "?") + ")"
            else:
                status = "SKIP (not selected)"
            emit("PLAN up " + environment + ": " + p + " -> " + status)
        _log(logging.INFO, "up", "dry run complete; nothing executed", environment=environment)
        return 0
    if from_phase:  # forget the records from that phase on: they are being redone
        for p in PHASES[PHASES.index(from_phase):]:
            state["phases"].pop(p, None)
    if not todo:
        emit("up " + environment + ": every phase is already completed (use --from PHASE to redo)")
        return 0
    for phase in todo:
        _log(logging.INFO, "up_phase", "phase start", environment=environment, phase=phase)
        emit("up " + environment + ": phase " + phase + " ...")
        started = time.monotonic()
        try:
            rc = phases[phase]()
            if rc not in (None, 0):
                raise PhaseFailed(phase + " exited with status " + str(rc))
        except KeyboardInterrupt:
            raise
        except Exception as exc:  # noqa: BLE001 - any failure stops the run
            msg = redact(str(exc))
            _log(logging.ERROR, "up_phase", "phase failed", environment=environment, phase=phase, error_code="phase_failed")
            resume = PROG + " up " + environment + (" --only " + phase if only else "")
            if is_expired_credentials(msg):
                err(PROG + ": phase '" + phase + "' failed: AWS credentials expired. Refresh credentials.env then rerun: ./"
                    + resume + "  (completed phases are kept)")
            else:
                err(PROG + ": phase '" + phase + "' failed: " + msg)
                err(PROG + ": resume with: ./" + resume)
            return 1
        state["phases"][phase] = {"completed_at": clock(), "commit": commit}
        save_state(path, environment, state)
        _log(logging.INFO, "up_phase", "phase done", environment=environment, phase=phase,
             duration_ms=int((time.monotonic() - started) * 1000))
    emit("up " + environment + ": phases completed: " + ", ".join(todo))
    return 0


# ---------------------------------------------------------------- notify hook

def _default_notify(environment: str, summary: Mapping[str, Any]) -> None:
    _log(logging.INFO, "notify", "notification not configured", environment=environment)


_notify_hook: Callable[[str, Mapping[str, Any]], None] = _default_notify


def register_notify_hook(fn: Optional[Callable[[str, Mapping[str, Any]], None]]) -> None:
    """Replace the notify phase body (None restores the default placeholder)."""
    global _notify_hook
    _notify_hook = fn or _default_notify


def notify_phase(environment: str, summary: Optional[Mapping[str, Any]] = None) -> int:
    access.setup_logging()
    _notify_hook(environment, dict(summary or {}))
    return 0


# ---------------------------------------------------------------- admin

def admin_secret_name(environment: str) -> str:
    return "sumak/" + environment + "/admin-bootstrap"


def admin_ids(environment: str) -> Dict[str, str]:
    """Deterministic ids: re-runs and --rotate-admin never create a second account."""
    base = uuid.uuid5(uuid.NAMESPACE_DNS, ADMIN_USERNAME + "." + environment + ".sumak")
    return {"user": str(base), "account": str(uuid.uuid5(base, "identity_account")),
            "role": str(uuid.uuid5(base, "role_assignment"))}


def admin_sql(environment: str, origin: str = "", subject: str = "") -> str:
    """Same rows as infra/k8s/qa/seed_demo_superadmin.sql, for this environment's realm. No secrets in it."""
    ids = admin_ids(environment)
    issuer = "http://keycloak.sumak-" + environment + ".svc.cluster.local:8080/realms/sumak-" + environment
    conflict = "ON CONFLICT DO NOTHING;"
    if origin:
        if environment != "qa" or not access.valid_qa_origin(origin):
            raise UpError("Invalid QA browser origin")
        issuer = origin + "/realms/sumak-qa"
        ids["user"] = str(uuid.UUID(subject))
        conflict = ("ON CONFLICT (id) DO UPDATE SET issuer=EXCLUDED.issuer, subject=EXCLUDED.subject, "
                    "row_version=identity_account.row_version+1 WHERE identity_account.channel='STAFF' "
                    "AND (identity_account.issuer,identity_account.subject) IS DISTINCT FROM "
                    "(EXCLUDED.issuer,EXCLUDED.subject);\n"
                    "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM identity_account WHERE id='" + ids["account"] +
                    "' AND channel='STAFF' AND status='ACTIVE' AND issuer='" + issuer +
                    "' AND subject='" + ids["user"] + "') THEN RAISE EXCEPTION 'QA account mismatch'; "
                    "END IF; END $$;")
    return ("BEGIN;\nSET LOCAL ROLE identity_owner;\n"
            "INSERT INTO identity_account (id, issuer, subject, channel, status, row_version)\n"
            "VALUES ('" + ids["account"] + "', '" + issuer + "', '" + ids["user"] + "', 'STAFF', 'ACTIVE', 1)\n"
            + conflict + "\n"
            "INSERT INTO role_assignment (id, account_id, role_code, scope_type, scope_ref, valid_from, granted_by_ref)\n"
            "VALUES ('" + ids["role"] + "', '" + ids["account"] + "', 'SUPER_ADMINISTRATOR', 'GLOBAL', 'GLOBAL',\n"
            "        CURRENT_TIMESTAMP, 'sumak-up')\nON CONFLICT DO NOTHING;\nCOMMIT;\n")


KCADM_SCRIPT = """set -e
K=/opt/keycloak/bin/kcadm.sh
export HOME=/tmp
$K config credentials --server http://localhost:8080 --realm master \\
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
if [ "__ROTATE__" = "1" ]; then $K delete users/__ID__ -r __REALM__ >/dev/null 2>&1 || true; fi
if $K get users/__ID__ -r __REALM__ >/dev/null 2>&1; then echo ADMIN_EXISTS; else $K create users -r __REALM__ -f - >/dev/null; echo ADMIN_CREATED; fi
"""


def keycloak_user_json(environment: str, password: str, require_change: bool = False) -> str:
    """User payload; require_change forces UPDATE_PASSWORD at first login (the stored password is only a bootstrap)."""
    user = {"id": admin_ids(environment)["user"], "username": ADMIN_USERNAME, "enabled": True,
            "firstName": "SUMAK", "lastName": "Administrator", "email": ADMIN_USERNAME + "@example.invalid",
            "emailVerified": True,
            "credentials": [{"type": "password", "value": password, "temporary": False}]}
    if require_change:
        user["requiredActions"] = ["UPDATE_PASSWORD"]
    return json.dumps(user)


def _run(runner, argv: List[str], env: Dict[str, str], stdin: Optional[str], what: str) -> Result:
    try:
        return runner(argv, dict(env), stdin)
    except Exception:
        raise UpError(what + ": failed to execute " + argv[0])


def run_admin(environment, env: Dict[str, str], repo_root: str, rotate: bool = False, runner=access.default_runner,
              emit: Callable[[str], None] = print, **tunnel_kwargs) -> int:
    """First administrator for qa/prod. NOT validated against a live Keycloak/RDS (NOT_RUN)."""
    access.setup_logging()
    name = environment.name
    if name not in SUPPORTED_ENVIRONMENTS:
        raise UpError("admin supports only " + "/".join(SUPPORTED_ENVIRONMENTS))
    profile, sname = environment.aws_profile, admin_secret_name(name)
    origin = env.get("SUMAK_QA_WEB_ORIGIN", "") if name == "qa" else ""
    subject = ""
    if origin and not access.valid_qa_origin(origin):
        raise UpError("Invalid QA browser origin")
    if origin and rotate:
        raise UpError("Rotate the QA browser administrator through a separate credential change")
    aws = ["aws", "--profile", profile, "--region", access.REGION]
    leaked: List[str] = []

    def redact(text: str) -> str:
        for s in leaked:
            if s:
                text = text.replace(s, "[REDACTED]")
        return text

    _log(logging.INFO, "admin", "start", environment=name, rotate=rotate)
    res = _run(runner, aws + ["secretsmanager", "get-secret-value", "--secret-id", sname, "--query", "SecretString",
                              "--output", "text"], env, None, "read admin secret")
    password, fresh = "", False
    if res.returncode == 0 and not rotate:
        try:
            password = json.loads(res.stdout)["password"]
        except (ValueError, KeyError, TypeError):
            raise UpError("admin secret " + sname + " has an unexpected format")
        leaked.append(password)
    elif res.returncode != 0 and "ResourceNotFoundException" not in (res.stderr or ""):
        raise UpError("cannot read the admin secret (AWS CLI status " + str(res.returncode) + ")")
    if not password:
        fresh = True
        password = _secrets.token_urlsafe(6)  # short on purpose: the admin must change it at first login
        leaked.append(password)
        body = json.dumps({"username": ADMIN_USERNAME, "password": password})
        if res.returncode == 0:  # --rotate-admin: new version of the existing secret
            argv = aws + ["secretsmanager", "put-secret-value", "--cli-input-json", "file:///dev/stdin", "--query", "Name",
                          "--output", "text"]
            payload = {"SecretId": sname, "SecretString": body}
        else:
            argv = aws + ["secretsmanager", "create-secret", "--cli-input-json", "file:///dev/stdin", "--query", "Name",
                          "--output", "text"]
            payload = {"Name": sname, "SecretString": body, "Description": "SUMAK " + name + " first administrator (synthetic)"}
        st = _run(runner, argv, env, json.dumps(payload), "store admin secret")
        if st.returncode != 0:  # secret first: a later failure never loses the password
            if name == "prod":
                raise UpError("cannot store the admin secret (AWS CLI status " + str(st.returncode) + ")")
            raise UpError("cannot store the admin secret (AWS CLI status " + str(st.returncode) + "): "
                          + redact((st.stderr or "").strip()[-200:]))
        _log(logging.INFO, "admin", "admin secret stored", environment=name, rotated=rotate)
    try:
        with access.terminate_on_signals(), access.eks_access(environment, repo_root, env, runner, **tunnel_kwargs) as eks:
            kenv = dict(env, KUBECONFIG=eks["kubeconfig"])
            script = (KCADM_SCRIPT.replace("__ROTATE__", "1" if (rotate and fresh) else "0")
                      .replace("__ID__", admin_ids(name)["user"]).replace("__REALM__", "sumak-" + name))
            payload = keycloak_user_json(name, password, require_change=not origin)
            if origin:
                # Keycloak generates the subject. Verify control before binding a privileged
                # account, even when the username already exists after a partial recovery.
                script = """set -eu
K=/opt/keycloak/bin/kcadm.sh
export HOME=/tmp/bootstrap-$$
mkdir -m 700 "$HOME"
trap 'rm -rf "$HOME"' EXIT
IFS= read -r grant
$K config credentials --config "$HOME/kcadm.config" --server http://localhost:8080 --realm master \\
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
lookup() { $K get users --config "$HOME/kcadm.config" -r sumak-qa -q username=sumak-admin -q exact=true --fields id; }
existing=$(lookup)
created=0
if [[ $existing == *'"id"'* ]]; then
  echo ADMIN_EXISTS
else
  $K create users --config "$HOME/kcadm.config" -r sumak-qa -f - >/dev/null
  created=1
  echo ADMIN_CREATED
fi
candidate=$(lookup)
exec 3<>/dev/tcp/127.0.0.1/8080
printf 'POST /realms/sumak-qa/protocol/openid-connect/token HTTP/1.1\\r\\nHost: localhost:8080\\r\\nConnection: close\\r\\nContent-Type: application/x-www-form-urlencoded\\r\\nContent-Length: %d\\r\\n\\r\\n%s' "${#grant}" "$grant" >&3
IFS= read -r -t 15 status <&3
[[ "$status" == "HTTP/1.1 200 "* ]]
exec 3>&-
[[ "$candidate" == "$(lookup)" ]]
# Forced only after the grant above proved control (a required action blocks the password grant),
# and only for a newly created account, so a rerun never undoes a password the person already chose.
if [ "$created" = "1" ]; then
  uid=$(printf '%s' "$candidate" | tr -d '\n' | sed 's/.*"id" *: *"\([^"]*\)".*/\1/')
  $K update "users/$uid" --config "$HOME/kcadm.config" -r sumak-qa -s 'requiredActions=["UPDATE_PASSWORD"]' >/dev/null
fi
printf '%s\\n' "$candidate"
"""
                grant = urllib.parse.urlencode(dict(client_id="sumak-qa-cli", grant_type="password",
                                                    username=ADMIN_USERNAME, password=password))
                payload = grant + "\n" + payload
            kc = _run(runner, ["kubectl", "exec", "-i", "--namespace", "sumak-" + name, "deploy/keycloak", "--",
                               "bash", "-c", script], kenv, payload, "keycloak user")
            if kc.returncode != 0:
                if origin:
                    raise UpError("QA administrator verification failed")
                raise UpError("keycloak admin user failed (kubectl status " + str(kc.returncode) + "): "
                              + redact((kc.stderr or "").strip()[-300:]))
            if origin:
                try:
                    marker, result = kc.stdout.strip().split("\n", 1)
                    if marker not in ("ADMIN_EXISTS", "ADMIN_CREATED"):
                        raise ValueError
                    [user] = json.loads(result)
                    subject = str(uuid.UUID(user["id"]))
                except (IndexError, ValueError, TypeError, KeyError, AttributeError):
                    raise UpError("Could not verify a unique QA administrator subject") from None
            _log(logging.INFO, "admin", "keycloak user ensured", environment=name,
                 created="ADMIN_CREATED" in kc.stdout, password_change_required=("ADMIN_CREATED" in kc.stdout or not origin))
        with access.terminate_on_signals(), access.rds_access(environment, env, runner, **tunnel_kwargs) as rds:
            info, port = rds["info"], rds["port"]
            if not info.master_secret_arn:
                raise UpError("RDS instance has no managed master secret")
            user, master_pw = read_master(runner, env, profile, info.master_secret_arn)
            leaked.append(master_pw)
            psql_env = dict(env, PGPASSWORD=master_pw, PGSSLMODE="require", PGCONNECT_TIMEOUT="15")
            ps = _run(runner, psql_argv(port, user, database="sumak_identity", extra=["-f", "-"]), psql_env,
                      admin_sql(name, origin, subject), "identity rows")
            if ps.returncode != 0:
                if origin:
                    raise UpError("QA administrator account binding failed")
                raise UpError("identity-svc rows failed (psql status " + str(ps.returncode) + "): "
                              + redact((ps.stderr or "").strip()[:300]))
    except (AccessError, BootstrapError) as exc:
        raise UpError(redact(str(exc)))
    _log(logging.INFO, "admin", "done", environment=name)
    emit("admin " + name + ": first administrator ready (username " + ADMIN_USERNAME + "); credential in Secrets Manager "
         + sname)
    emit("read it with: aws secretsmanager get-secret-value --secret-id " + sname + " --query SecretString --output text")
    return 0


# ---------------------------------------------------------------- smoke

class _PinnedConnection(http.client.HTTPSConnection):
    """HTTPS to the load balancer address, verified against the name in its listener certificate."""

    def __init__(self, host: str, port: int, server_name: str, context: ssl.SSLContext, timeout: float):
        super().__init__(host, port, timeout=timeout, context=context)
        self._server_name, self._verified_context = server_name, context

    def connect(self) -> None:
        sock = socket.create_connection((self.host, self.port), self.timeout)
        try:
            self.sock = self._verified_context.wrap_socket(sock, server_hostname=self._server_name)
        except OSError:
            sock.close()
            raise


def pinned_fetch(pem: str, server_name: str) -> Callable[[str], int]:
    """GET that trusts the listener certificate (plus the system CAs) and checks its name; 0 when unreachable."""
    context = ssl.create_default_context()
    context.load_verify_locations(cadata=pem)

    def fetch(url: str, timeout: float = 10.0) -> int:
        parts = urllib.parse.urlsplit(url)
        connection = _PinnedConnection(parts.hostname or "", parts.port or 443, server_name, context, timeout)
        try:
            # The gateway rejects requests without a User-Agent (403), so identify the probe.
            connection.request("GET", parts.path or "/", headers={"User-Agent": "sumak-smoke"})
            return connection.getresponse().status
        except (OSError, http.client.HTTPException) as exc:
            _log(logging.DEBUG, "smoke", "probe failed", error_code=type(exc).__name__)
            return 0
        finally:
            connection.close()

    return fetch


def _aws_read(runner, env: Dict[str, str], environment, what: str, args: List[str]):
    argv = ["aws", "--profile", environment.aws_profile, "--region", access.REGION, *args, "--output", "json"]
    res = _run(runner, argv, env, None, what)
    try:
        value = json.loads(res.stdout) if res.returncode == 0 else None
    except ValueError:
        value = None
    if not value:
        _log(logging.ERROR, "smoke", "cannot read the listener certificate", error_code="certificate_unavailable",
             step=what, environment=environment.name)
        raise UpError("smoke: cannot " + what + " (status " + str(res.returncode) + "): "
                      + (res.stderr or "").strip()[-200:])
    return value


def listener_certificate(runner, env: Dict[str, str], environment):
    """(PEM certificate and chain, certificate name) of the load balancer HTTPS listener, read from ELBv2 and ACM."""
    balancer = _aws_read(runner, env, environment, "describe load balancer",
                         ["elbv2", "describe-load-balancers", "--names", "sumak-" + environment.name,
                          "--query", "LoadBalancers[0].LoadBalancerArn"])
    arn = _aws_read(runner, env, environment, "describe listeners",
                    ["elbv2", "describe-listeners", "--load-balancer-arn", balancer,
                     "--query", "Listeners[?Port==`443`].Certificates[0].CertificateArn | [0]"])
    body = _aws_read(runner, env, environment, "get certificate",
                     ["acm", "get-certificate", "--certificate-arn", arn])
    name = _aws_read(runner, env, environment, "describe certificate",
                     ["acm", "describe-certificate", "--certificate-arn", arn, "--query", "Certificate.DomainName"])
    pem = "\n".join(part for part in (body.get("Certificate"), body.get("CertificateChain")) if part)
    return pem, name.replace("*", "smoke", 1)


def alb_dns(runner, env: Dict[str, str], environment) -> str:
    argv = ["aws", "--profile", environment.aws_profile, "--region", access.REGION, "elbv2", "describe-load-balancers",
            "--names", "sumak-" + environment.name, "--query", "LoadBalancers[0].DNSName", "--output", "text"]
    res = _run(runner, argv, env, None, "describe load balancer")
    dns = (res.stdout or "").strip()
    if res.returncode != 0 or not dns or dns == "None":
        raise UpError("cannot resolve the ALB DNS name (elbv2 describe-load-balancers status " + str(res.returncode) + "): "
                      + (res.stderr or "").strip()[-200:])
    return dns


def run_smoke(environment, env: Dict[str, str], runner=access.default_runner,
              fetch: Optional[Callable[[str], int]] = None,
              sleep: Callable[[float], None] = time.sleep, clock: Callable[[], float] = time.monotonic,
              timeout: float = 300.0, emit: Callable[[str], None] = print) -> int:
    access.setup_logging()
    name = environment.name
    dns = alb_dns(runner, env, environment)
    url = "https://" + dns + SMOKE_PATH
    fetch = fetch or pinned_fetch(*listener_certificate(runner, env, environment))
    deadline, delay, attempt, last = clock() + timeout, 5.0, 0, 0
    while True:
        attempt += 1
        last = fetch(url)
        _log(logging.DEBUG, "smoke", "probe", environment=name, attempt=attempt, status=last)
        if last == 200:
            break
        if clock() + delay > deadline:
            _log(logging.ERROR, "smoke", "smoke failed", environment=name, error_code="smoke_failed", attempts=attempt)
            raise UpError("smoke failed: https://" + dns + SMOKE_PATH + " did not answer 200 within " + str(int(timeout))
                          + "s (last status " + str(last) + ")")
        sleep(delay)
        delay = min(delay * 2, 30.0)
    _log(logging.INFO, "smoke", "ready", environment=name, attempts=attempt)
    emit("smoke " + name + ": OK  URL https://" + dns + "/  admin secret " + admin_secret_name(name))
    return 0
