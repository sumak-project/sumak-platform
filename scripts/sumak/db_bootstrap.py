#!/usr/bin/env python3
"""`sumak db-bootstrap <qa|prod>` (SCRUM-289): idempotent databases and least-privilege roles; stdlib only.

For identity-svc, config-svc, citizen-profile-svc and (QA only) notification-svc, incident-svc, geo-svc, works-svc, budget-svc, media-svc, registry-svc and the three vote services
(database sumak_incident_write / sumak_geo, with the postgis extension) it creates (only when missing)
<svc>_owner (NOLOGIN), <svc>_migration and <svc>_runtime (LOGIN, no superuser/createdb/createrole), the
database sumak_<svc> owned by the owner role, and the grants/default privileges of the former
infra/accounts/*/postgresql/bootstrap.sql. Passwords (32 random bytes, hex) are stored in Secrets Manager
under the names the deploy scripts read (`rds-core-<env>/<svc>-<migration|runtime>`, plain string value);
deploy.py builds Kubernetes Secrets from them. QA Keycloak runs its own schema upgrades with one login.

Safe to re-run: an existing role keeps its password and its secret is not touched unless --rotate.
The RDS master secret is read from Secrets Manager into memory and handed to psql only through the
PGPASSWORD environment variable; generated passwords live in a 0600 file under tmpfs (or the temp dir),
removed in `finally`, and in no argv. Logs never carry secrets, secret names or ARNs.
"""
from __future__ import annotations

import contextlib
import json
import logging
import os
import secrets as _secrets
import shutil
import tempfile
from typing import Callable, Dict, List, Optional, Sequence, Tuple

import access
from access import AccessError, Result, _log
from images import ImagesError, release_names

# (secret/role prefix, database suffix, service name)
SERVICES: Tuple[Tuple[str, str, str], ...] = (
    ("identity", "identity", "identity-svc"),
    ("config", "config", "config-svc"),
    ("citizen", "citizen", "citizen-profile-svc"),
    ("notification", "notification", "notification-svc"),
    ("incident", "incident_write", "incident-svc"),
    ("geo", "geo", "geo-svc"),
    ("works", "works_write", "works-svc"),
    ("budget", "budget_write", "budget-svc"),
    ("media", "media", "media-svc"),
    ("registry", "registry", "registry-svc"),
    ("vote_eligibility", "vote_eligibility", "vote-eligibility-svc"),
    ("ballot", "vote_ballot", "vote-ballot-svc"),  # urna store: its own database and roles, never shared
    ("vote_tally", "vote_tally", "vote-tally-svc"),
    ("engagement", "engagement", "engagement-svc"),
)
# Created by the RDS master user: the migration role cannot create extensions.
POSTGIS_PREFIXES = ("incident", "geo")
KINDS = ("migration", "runtime")
SUPPORTED_ENVIRONMENTS = ("qa", "prod")


class BootstrapError(Exception):
    """Fatal bootstrap error."""


def database_services(environment: str) -> List[Tuple[str, str, str]]:
    try:
        allowed = release_names(environment)
    except ImagesError as exc:
        raise BootstrapError(str(exc)) from exc
    services = [service for service in SERVICES if service[2] in allowed]
    if environment == "qa" and "keycloak" in allowed:
        services.append(("keycloak", "keycloak", "keycloak"))
    return services


def login_kinds(prefix: str) -> Tuple[str, ...]:
    return ("runtime",) if prefix == "keycloak" else KINDS


def role_names(environment: str = "qa") -> List[str]:
    return [p + "_" + k for p, _d, _s in database_services(environment) for k in login_kinds(p)]


def secret_name(environment: str, role: str) -> str:
    """rds-core-<env>/<svc>-<kind>, e.g. rds-core-qa/identity-migration (same names as the shell scripts)."""
    return "rds-core-" + environment + "/" + role.replace("_", "-")


def build_sql(pending: Sequence[str], rotate: Sequence[str], environment: str = "qa") -> str:
    """psql script; every statement is idempotent. `pending` roles are created with the psql variable
    <role>_password (set before this script runs); `rotate` roles get ALTER ROLE ... PASSWORD."""
    lines = ["\\set ON_ERROR_STOP on", ""]
    for p, d, _s in database_services(environment):
        owner, db = p + "_owner", "sumak_" + d
        lines += [
            "\\connect postgres",
            "SELECT 'CREATE ROLE " + owner + " NOLOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '" + owner + "') \\gexec",
            "GRANT " + owner + " TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;",
        ]
        for k in login_kinds(p):
            role = p + "_" + k
            if role in pending:
                lines.append("SELECT format('CREATE ROLE %I LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT', '"
                             + role + "', :'" + role + "_password') WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '"
                             + role + "') \\gexec")
            elif role in rotate:
                lines.append("ALTER ROLE " + role + " PASSWORD :'" + role + "_password';")
        lines += [
            "SELECT 'CREATE DATABASE " + db + " OWNER " + owner + "' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = '"
            + db + "') \\gexec",
            "\\connect " + db,
            "REVOKE CONNECT, TEMPORARY ON DATABASE " + db + " FROM PUBLIC;",
        ]
        if p in POSTGIS_PREFIXES:
            lines.append("CREATE EXTENSION IF NOT EXISTS postgis;")
        if p == "keycloak":
            # Liquibase creates and upgrades its own objects, without database ownership.
            lines += [
                "GRANT CONNECT ON DATABASE sumak_keycloak TO keycloak_runtime;",
                "GRANT USAGE, CREATE ON SCHEMA public TO keycloak_runtime;",
                "",
            ]
            continue
        lines += [
            "GRANT CONNECT ON DATABASE " + db + " TO " + p + "_migration, " + p + "_runtime;",
            "GRANT " + owner + " TO " + p + "_migration;",
            "ALTER DEFAULT PRIVILEGES FOR ROLE " + owner + " IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO " + p + "_runtime;",
            "ALTER DEFAULT PRIVILEGES FOR ROLE " + owner + " IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO " + p + "_runtime;",
            "",
        ]
    return "\n".join(lines) + "\n"


def _redact(msg: str, secret_values: Sequence[str]) -> str:
    for s in secret_values:
        if s:
            msg = msg.replace(s, "[REDACTED]")
    return msg


def _workdir(environment: str) -> str:
    if environment == "prod":
        try:
            base = access.production_tmpfs()
        except AccessError as exc:
            raise BootstrapError(str(exc)) from None
    else:
        base = access.private_tmpfs()  # None: the default temp directory; mkdtemp is 0700 either way
    d = tempfile.mkdtemp(prefix="sumak-db.", dir=base)
    os.chmod(d, 0o700)
    return d


def _write_private(path: str, content: str) -> None:
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as fh:
        fh.write(content)


def _aws_cli(runner, env, profile: str, args: Sequence[str]) -> Result:
    argv = ["aws", "--profile", profile, "--region", access.REGION, *args]
    try:
        return runner(argv, dict(env))
    except Exception:
        return Result(1, "", "failed to execute the AWS CLI")


def read_master(runner, env, profile: str, secret_arn: str) -> Tuple[str, str]:
    """(username, password) of the RDS master secret, in memory only."""
    res = _aws_cli(runner, env, profile, ["secretsmanager", "get-secret-value", "--secret-id", secret_arn,
                                          "--query", "SecretString", "--output", "text"])
    if res.returncode != 0:
        raise BootstrapError("cannot read the RDS master secret (AWS CLI status " + str(res.returncode) + ")")
    try:
        data = json.loads(res.stdout)
        return data["username"], data["password"]
    except (ValueError, KeyError, TypeError):
        raise BootstrapError("RDS master secret has an unexpected format")


def psql_argv(port: int, user: str, database: str = "postgres", extra: Sequence[str] = ()) -> List[str]:
    """No password and no secret in argv; PGPASSWORD travels in the environment."""
    return ["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1", "-p", str(port), "-U", user, "-d", database, *extra]


def existing_roles(runner, psql_env: Dict[str, str], port: int, user: str, wanted: Sequence[str]) -> List[str]:
    names = ",".join("'" + r + "'" for r in wanted)
    res = runner(psql_argv(port, user, extra=["-t", "-A", "-c", "SELECT rolname FROM pg_roles WHERE rolname IN (" + names + ")"]),
                 dict(psql_env))
    if res.returncode != 0:
        raise BootstrapError("cannot query existing roles (psql status " + str(res.returncode) + ")")
    return sorted(set(line.strip() for line in res.stdout.splitlines() if line.strip()))


def verify_login(runner, env, profile: str, environment: str, port: int, role: str, database: str) -> None:
    """Check the current service credential, never the master connection or a password prompt."""
    _log(logging.DEBUG, "db_verify_login", "checking existing role", environment=environment)
    secret = _aws_cli(runner, env, profile, ["secretsmanager", "get-secret-value", "--secret-id",
                                            secret_name(environment, role), "--query", "SecretString", "--output", "text"])
    password = secret.stdout.removesuffix("\n")
    if secret.returncode or not password.strip() or password == "None":
        raise BootstrapError("cannot read current credential for " + role)
    args = psql_argv(port, role, database, ["-w", "-t", "-A", "-c", "SELECT current_user;"])
    try:
        result = runner(args, dict(env, PGPASSWORD=password, PGSSLMODE="require", PGCONNECT_TIMEOUT="15"))
    except Exception:
        raise BootstrapError("cannot verify database login for " + role) from None
    if result.returncode or result.stdout.strip() != role:
        raise BootstrapError("database login verification failed for " + role)


def store_secret(runner, env, profile: str, name: str, path: str) -> None:
    """put-secret-value from a 0600 file (never argv); create-secret if the placeholder is absent."""
    res = _aws_cli(runner, env, profile, ["secretsmanager", "put-secret-value", "--secret-id", name,
                                          "--secret-string", "file://" + path, "--query", "Name", "--output", "text"])
    if res.returncode == 0:
        return
    if "ResourceNotFoundException" in (res.stderr or ""):
        _log(logging.WARNING, "store_secret", "secret placeholder missing; creating it", error_code="secret_placeholder_missing")
        res = _aws_cli(runner, env, profile, ["secretsmanager", "create-secret", "--name", name,
                                              "--secret-string", "file://" + path, "--query", "Name", "--output", "text"])
        if res.returncode == 0:
            return
    raise BootstrapError("cannot store a service credential in Secrets Manager (AWS CLI status " + str(res.returncode) + ")")


def run_db_bootstrap(environment, env: Dict[str, str], repo_root: str, rotate: bool = False,
                     runner=access.default_runner, emit: Callable[[str], None] = print,
                     **tunnel_kwargs) -> int:
    access.setup_logging()
    name = environment.name
    if name not in SUPPORTED_ENVIRONMENTS:
        raise BootstrapError("db-bootstrap supports only " + "/".join(SUPPORTED_ENVIRONMENTS) + " (dev databases are brought up locally)")
    profile = environment.aws_profile
    services = [s for _p, _d, s in database_services(name)]
    wanted = role_names(name)
    _log(logging.INFO, "db_bootstrap", "start", environment=name, rotate=rotate, services=",".join(services))
    work = _workdir(name)
    leaked: List[str] = []
    try:
        with access.terminate_on_signals(), access.rds_access(environment, env, runner, **tunnel_kwargs) as rds:
            info, port = rds["info"], rds["port"]
            if not info.master_secret_arn:
                raise BootstrapError("RDS instance has no managed master secret")
            user, master_pw = read_master(runner, env, profile, info.master_secret_arn)
            leaked.append(master_pw)
            psql_env = dict(env)
            psql_env.update({"PGPASSWORD": master_pw, "PGSSLMODE": "require", "PGCONNECT_TIMEOUT": "15"})
            present = existing_roles(runner, psql_env, port, user, wanted)
            pending = [r for r in wanted if r not in present]
            rotating = [r for r in present if rotate and r in wanted]
            if name == "prod":
                for prefix, suffix, _ in database_services(name):
                    for kind in KINDS:
                        role = prefix + "_" + kind
                        if role in present:
                            verify_login(runner, env, profile, name, port, role, "sumak_" + suffix)
                _log(logging.INFO, "db_verify_login", "existing logins verified", environment=name, count=len(present))
            _log(logging.INFO, "db_bootstrap", "role state", environment=name, existing=len(present), to_create=len(pending),
                 to_rotate=len(rotating))
            passwords = {r: _secrets.token_hex(32) for r in pending + rotating}
            leaked.extend(passwords.values())
            files: Dict[str, str] = {}
            for r, pw in passwords.items():
                files[r] = os.path.join(work, r)
                _write_private(files[r], pw)

            # New roles: store the secret FIRST, so a failure after role creation never loses a password.
            for r in pending:
                store_secret(runner, env, profile, secret_name(name, r), files[r])
            sql_path = os.path.join(work, "run.sql")
            header = "".join("\\set %s_password `cat %s`\n" % (r, files[r]) for r in passwords)
            _write_private(sql_path, header + build_sql(pending, rotating, name))
            res = runner(psql_argv(port, user, extra=["-f", sql_path]), dict(psql_env))
            if res.returncode != 0:
                _log(logging.ERROR, "db_bootstrap", "psql failed", environment=name, error_code="psql_failed")
                raise BootstrapError("psql failed (status " + str(res.returncode) + "): "
                                     + _redact((res.stderr or "").strip()[:300], leaked))
            # Rotated roles: the database changed first, then the secret.
            for r in rotating:
                store_secret(runner, env, profile, secret_name(name, r), files[r])
            for r in present:
                if r not in rotating:
                    _log(logging.DEBUG, "db_bootstrap", "role already exists; password and secret untouched", role=r)
        _log(logging.INFO, "db_bootstrap", "done", environment=name, created=len(pending), rotated=len(rotating))
        emit("db-bootstrap " + name + ": " + str(len(pending)) + " role(s) created, " + str(len(rotating)) + " rotated, "
             + str(len(present) - len(rotating)) + " unchanged; databases ensured for " + ", ".join(services))
        return 0
    except AccessError as exc:
        _log(logging.ERROR, "db_bootstrap", "access failed", environment=name, error_code="access_failed")
        raise BootstrapError(_redact(str(exc), leaked))
    finally:
        shutil.rmtree(work, ignore_errors=True)
