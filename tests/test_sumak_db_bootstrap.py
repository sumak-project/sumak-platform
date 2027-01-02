"""Unit tests for scripts/sumak/db_bootstrap.py (SCRUM-289). subprocess/AWS fully mocked."""
from __future__ import annotations

import json
import logging
import io
import os
import re
import sys
import unittest
from unittest import mock
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
import access  # noqa: E402
import db_bootstrap as dbb  # noqa: E402
import environments  # noqa: E402
sys.path.insert(0, str(REPO_ROOT / "tests"))
from test_sumak_access import FakePopen, MASTER_ARN, use_private_runtime_dir  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
MASTER_PW = "master-PASSWORD-xyz"
TUNNEL = dict(popen=None, port_factory=lambda: 46000, probe=lambda p: True, sleep=lambda s: None)


class Fake:
    """Records calls; captures file contents handed over by path while they still exist."""

    def __init__(self, existing=(), psql_rc=0, missing_secret=False, secret_values=None,
                 probe_rc=0, probe_stderr=""):
        self.calls, self.existing, self.psql_rc, self.missing_secret = [], list(existing), psql_rc, missing_secret
        self.secret_values = secret_values or {}
        self.probe_rc, self.probe_stderr = probe_rc, probe_stderr
        self.sql, self.stored, self.psql_env = None, {}, []
        self.created = []

    def __call__(self, argv, env, stdin_text=None):
        self.calls.append((list(argv), dict(env)))
        if argv[0] == "aws":
            if "ec2" in argv:
                return access.Result(0, json.dumps({"Reservations": [{"Instances": [{"InstanceId": "i-1"}]}]}), "")
            if "rds" in argv:
                return access.Result(0, json.dumps({"DBInstances": [{"Endpoint": {"Address": "h.rds", "Port": 5432},
                                                                      "MasterUserSecret": {"SecretArn": MASTER_ARN}}]}), "")
            if "get-secret-value" in argv:
                if "--output" in argv and argv[argv.index("--output") + 1] == "text":
                    secret_id = argv[argv.index("--secret-id") + 1]
                    if secret_id == MASTER_ARN:
                        return access.Result(0, json.dumps({"username": "sumak_admin", "password": MASTER_PW}), "")
                    return access.Result(0, self.secret_values.get(secret_id, ""), "")
                return access.Result(0, json.dumps({"username": "sumak_admin", "password": MASTER_PW}), "")
            if "put-secret-value" in argv or "create-secret" in argv:
                name = argv[argv.index("--secret-id") + 1] if "--secret-id" in argv else argv[argv.index("--name") + 1]
                if "put-secret-value" in argv and self.missing_secret:
                    return access.Result(254, "", "An error occurred (ResourceNotFoundException)")
                path = argv[argv.index("--secret-string") + 1][len("file://"):]
                self.stored[name] = Path(path).read_text()
                self.created.append(argv[3] if False else ("create" if "create-secret" in argv else "put"))
                return access.Result(0, name, "")
        if argv[0] == "psql":
            self.psql_env.append(env)
            if "-c" in argv:
                if "SELECT current_user" in argv[argv.index("-c") + 1]:
                    role = argv[argv.index("-U") + 1]
                    return access.Result(self.probe_rc, role + "\n" if not self.probe_rc else "",
                                         self.probe_stderr)
                return access.Result(0, "\n".join(self.existing) + "\n", "")
            self.sql = Path(argv[argv.index("-f") + 1]).read_text()
            return access.Result(self.psql_rc, "", "ERROR: boom" if self.psql_rc else "")
        return access.Result(1, "", "unexpected")


def run(fake, rotate=False, popen=None):
    out = []
    kw = dict(TUNNEL)
    kw["popen"] = popen or FakePopen()
    rc = dbb.run_db_bootstrap(QA, {}, str(REPO_ROOT), rotate=rotate, runner=fake, emit=out.append, **kw)
    return rc, out


class DbBootstrapTests(unittest.TestCase):
    def setUp(self):
        use_private_runtime_dir(self)

    def test_postgis_only_for_the_spatial_databases_and_never_in_prod(self):
        sql = dbb.build_sql(dbb.role_names(), [])
        for db in ("sumak_incident_write", "sumak_geo"):
            block = sql.split("\\connect " + db + "\n", 1)[1].split("\\connect postgres", 1)[0]
            self.assertIn("CREATE EXTENSION IF NOT EXISTS postgis;", block)
        self.assertEqual(sql.count("CREATE EXTENSION"), 2)
        self.assertNotIn("postgis", dbb.build_sql([], [], "prod"))

    def test_works_is_registered_without_postgis(self):
        self.assertIn(("works", "works_write", "works-svc"), dbb.SERVICES)
        self.assertNotIn("works", dbb.POSTGIS_PREFIXES)
        sql = dbb.build_sql(dbb.role_names(), [])
        self.assertNotIn("\\connect sumak_works_write\nCREATE EXTENSION", sql)
        self.assertEqual(sql.count("CREATE EXTENSION"), 2)

    def test_all_services_handled(self):
        f = Fake()
        rc, _ = run(f)
        self.assertEqual(rc, 0)
        databases = {"incident": "sumak_incident_write", "works": "sumak_works_write", "budget": "sumak_budget_write",
                     "ballot": "sumak_vote_ballot"}
        for svc in ("identity", "config", "citizen", "notification", "incident", "geo", "works", "budget", "media", "registry", "vote_eligibility", "ballot", "vote_tally", "engagement"):
            for kind in ("migration", "runtime"):
                self.assertIn("rds-core-qa/%s-%s" % (svc.replace("_", "-"), kind), f.stored)
                self.assertIn("CREATE ROLE %s_%s" % (svc, kind) if False else "'%s_%s'" % (svc, kind), f.sql)
            self.assertIn("CREATE DATABASE " + databases.get(svc, "sumak_" + svc), f.sql)
            self.assertIn(svc + "_owner", f.sql)
        self.assertEqual(len(f.stored), 29)  # +engagement; +works (SCRUM-361), +budget (SCRUM-367), +media (SCRUM-374) migration/runtime

    def test_qa_bootstraps_keycloak_runtime_without_migration_role(self):
        f = Fake()
        rc, _ = run(f)
        self.assertEqual(rc, 0)
        self.assertIn("rds-core-qa/keycloak-runtime", f.stored)
        self.assertNotIn("rds-core-qa/keycloak-migration", f.stored)
        self.assertIn("CREATE ROLE keycloak_owner NOLOGIN", f.sql)
        self.assertIn("'keycloak_runtime'", f.sql)
        self.assertNotIn("'keycloak_migration'", f.sql)
        self.assertIn("CREATE DATABASE sumak_keycloak OWNER keycloak_owner", f.sql)
        self.assertIn("GRANT USAGE, CREATE ON SCHEMA public TO keycloak_runtime", f.sql)

    def test_prod_bootstraps_only_its_three_owned_databases(self):
        prod = environments.ENVIRONMENTS["prod"]
        f = Fake()
        kwargs = dict(TUNNEL, popen=FakePopen())
        rc = dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), runner=f, emit=lambda _: None, **kwargs)
        self.assertEqual(rc, 0)
        self.assertEqual(len(f.stored), 6)
        self.assertEqual({name.split("/")[-1] for name in f.stored},
                         {f"{svc}-{kind}" for svc in ("identity", "config", "citizen")
                          for kind in ("migration", "runtime")})
        self.assertIn("CREATE DATABASE sumak_identity", f.sql)
        self.assertIn("CREATE DATABASE sumak_config", f.sql)
        self.assertIn("CREATE DATABASE sumak_citizen", f.sql)
        self.assertNotIn("sumak_notification", f.sql)
        self.assertEqual(len(re.findall(r"(?m)^CREATE ROLE", f.sql)), 0)
        self.assertEqual(f.sql.count("ALTER ROLE"), 0)

    def test_prod_rotation_rewrites_all_six_owned_credentials(self):
        prod = environments.ENVIRONMENTS["prod"]
        roles = dbb.role_names("prod")
        f = Fake(existing=roles, secret_values={dbb.secret_name("prod", role): "current-" + role
                                                for role in roles})
        kwargs = dict(TUNNEL, popen=FakePopen())
        rc = dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), rotate=True, runner=f,
                                  emit=lambda _: None, **kwargs)
        self.assertEqual(rc, 0)
        self.assertEqual(len(f.stored), 6)
        self.assertEqual(f.sql.count("ALTER ROLE"), 6)
        self.assertEqual({name.split("/")[-1] for name in f.stored},
                         {f"{svc}-{kind}" for svc in ("identity", "config", "citizen")
                          for kind in ("migration", "runtime")})

    def test_prod_existing_nonrotating_roles_verify_current_secret_on_owned_database_before_writes(self):
        prod = environments.ENVIRONMENTS["prod"]
        roles = dbb.role_names("prod")
        secret_values = {dbb.secret_name("prod", role): "current-" + role for role in roles}
        f = Fake(existing=roles, secret_values=secret_values)
        kwargs = dict(TUNNEL, popen=FakePopen())

        rc = dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), runner=f, emit=lambda _: None, **kwargs)

        self.assertEqual(rc, 0)
        self.assertEqual(f.stored, {})
        probes = [(argv, env) for argv, env in f.calls
                  if argv[0] == "psql" and "-c" in argv
                  and "SELECT current_user" in argv[argv.index("-c") + 1]]
        self.assertEqual(len(probes), len(roles))
        self.assertEqual({argv[argv.index("-U") + 1] for argv, _ in probes}, set(roles))
        for argv, env in probes:
            role = argv[argv.index("-U") + 1]
            self.assertIn("-w", argv)
            self.assertIn("-t", argv)
            self.assertIn("-A", argv)
            self.assertEqual(argv[argv.index("-d") + 1], "sumak_" + role.split("_", 1)[0])
            self.assertEqual(argv[argv.index("-c") + 1].rstrip(";"), "SELECT current_user")
            self.assertEqual(env["PGPASSWORD"], secret_values[dbb.secret_name("prod", role)])
            self.assertEqual(env["PGSSLMODE"], "require")
        first_write = next(i for i, (argv, _) in enumerate(f.calls)
                           if (argv[0] == "psql" and "-f" in argv)
                           or (argv[0] == "aws" and ("put-secret-value" in argv or "create-secret" in argv)))
        self.assertTrue(all(f.calls.index((argv, env)) < first_write for argv, env in probes))
        self.assertNotIn("ALTER ROLE", f.sql)

    def test_prod_existing_role_login_failure_aborts_before_writes_and_redacts_failure(self):
        prod = environments.ENVIRONMENTS["prod"]
        roles = dbb.role_names("prod")
        current_secret = "sensitive-current-role-secret"
        diagnostic = "password authentication failed for " + current_secret
        f = Fake(existing=roles, secret_values={dbb.secret_name("prod", role): current_secret
                                                for role in roles},
                 probe_rc=2, probe_stderr=diagnostic)
        kwargs = dict(TUNNEL, popen=FakePopen())
        output = []

        with self.assertRaises(dbb.BootstrapError) as raised:
            dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), runner=f, emit=output.append, **kwargs)

        self.assertEqual(f.stored, {})
        self.assertIsNone(f.sql)
        self.assertNotIn(current_secret, str(raised.exception))
        self.assertNotIn(diagnostic, str(raised.exception))
        self.assertEqual(output, [])
        self.assertFalse(any(argv[0] == "aws" and
                             ("put-secret-value" in argv or "create-secret" in argv)
                             for argv, _ in f.calls))
        probes = [(argv, env) for argv, env in f.calls
                  if argv[0] == "psql" and "-c" in argv
                  and "SELECT current_user" in argv[argv.index("-c") + 1]]
        self.assertEqual(len(probes), 1)
        self.assertIn("-w", probes[0][0])

    def test_prod_rotation_still_preflights_before_any_write(self):
        prod = environments.ENVIRONMENTS["prod"]
        roles = dbb.role_names("prod")
        current_secret = "sensitive-current-role-secret"
        f = Fake(existing=roles, secret_values={dbb.secret_name("prod", role): current_secret
                                                for role in roles},
                 probe_rc=2, probe_stderr="authentication failed")
        kwargs = dict(TUNNEL, popen=FakePopen())

        with self.assertRaises(dbb.BootstrapError):
            dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), rotate=True, runner=f,
                                 emit=lambda _: None, **kwargs)

        self.assertIsNone(f.sql)
        self.assertEqual(f.stored, {})
        self.assertFalse(any(argv[0] == "aws" and
                             ("put-secret-value" in argv or "create-secret" in argv)
                             for argv, _ in f.calls))
        self.assertEqual(sum(1 for argv, _ in f.calls
                             if argv[0] == "psql" and "-c" in argv
                             and "SELECT current_user" in argv[argv.index("-c") + 1]), 1)

    def test_prod_tmpfs_access_error_is_converted_and_prevents_persistent_fallback(self):
        prod = environments.ENVIRONMENTS["prod"]
        calls = []

        def fail_runner(argv, env, stdin_text=None):
            calls.append(list(argv))
            raise access.AccessError("production tmpfs unavailable")

        with mock.patch.object(access, "production_tmpfs",
                               side_effect=access.AccessError("production tmpfs unavailable")):
            with self.assertRaisesRegex(dbb.BootstrapError, "production tmpfs unavailable"):
                dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), runner=fail_runner,
                                     emit=lambda _: None, **dict(TUNNEL, popen=FakePopen()))

        self.assertEqual(calls, [])
        self.assertFalse(any(Path(p).name in {"session.env", "credentials.env"}
                             for p in (REPO_ROOT / ".sumak").rglob("*")))

    def test_fresh_and_rotated_production_secrets_are_redacted_from_logs_output_and_argv(self):
        prod = environments.ENVIRONMENTS["prod"]
        for rotate, existing in ((False, ()), (True, dbb.role_names("prod"))):
            with self.subTest(rotate=rotate):
                buf = io.StringIO()
                handler = logging.StreamHandler(buf)
                access.LOG.addHandler(handler)
                access.LOG.setLevel(logging.DEBUG)
                roles = dbb.role_names("prod")
                fake = Fake(existing=existing,
                            secret_values={dbb.secret_name("prod", role): "existing-" + role
                                           for role in roles})
                output = []
                try:
                    kwargs = dict(TUNNEL, popen=FakePopen())
                    self.assertEqual(dbb.run_db_bootstrap(
                        prod, {}, str(REPO_ROOT), rotate=rotate, runner=fake,
                        emit=output.append, **kwargs), 0)
                finally:
                    access.LOG.removeHandler(handler)

                serialized_argv = json.dumps([argv for argv, _ in fake.calls])
                combined = buf.getvalue() + "\n".join(output) + serialized_argv
                for secret in [MASTER_PW, *fake.stored.values()]:
                    self.assertNotIn(secret, combined)

    def test_sql_is_idempotent(self):
        sql = dbb.build_sql(dbb.role_names(), [])
        for stmt in re.findall(r"^SELECT .*?\\gexec$", sql, re.M):
            self.assertIn("WHERE NOT EXISTS", stmt)
        self.assertNotRegex(sql, r"(?m)^CREATE (ROLE|DATABASE)")  # only guarded creation via \gexec
        self.assertNotIn("ALTER ROLE", sql)  # no rotation by default
        self.assertIn("\\set ON_ERROR_STOP on", sql)
        self.assertIn("NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT", sql)

    def test_existing_roles_untouched_without_rotate(self):
        existing = dbb.role_names()
        f = Fake(existing=existing)
        rc, out = run(f)
        self.assertEqual(rc, 0)
        self.assertEqual(f.stored, {})            # no secret rewritten
        self.assertNotIn("password", f.sql.lower().replace("on_error_stop", ""))  # no password statements at all
        self.assertIn("0 role(s) created, 0 rotated", out[0])

    def test_partial_state_creates_only_missing(self):
        f = Fake(existing=["identity_migration", "identity_runtime"])
        run(f)
        self.assertNotIn("rds-core-qa/identity-migration", f.stored)
        self.assertEqual(len(f.stored), 27)

    def test_rotate_only_when_requested(self):
        existing = dbb.role_names()
        f = Fake(existing=existing)
        run(f, rotate=True)
        self.assertEqual(len(f.stored), 29)
        self.assertEqual(f.sql.count("ALTER ROLE"), 29)
        f2 = Fake(existing=existing)
        run(f2, rotate=False)
        self.assertEqual(f2.stored, {})

    def test_no_secret_in_argv_logs_or_output(self):
        buf = io.StringIO()
        h = logging.StreamHandler(buf)
        access.LOG.addHandler(h)
        access.LOG.setLevel(logging.DEBUG)
        f = Fake()
        try:
            rc, out = run(f)
        finally:
            access.LOG.removeHandler(h)
        secrets = [MASTER_PW] + list(f.stored.values())
        blob = buf.getvalue() + "\n".join(out) + json.dumps([c[0] for c in f.calls])
        for s in secrets:
            self.assertNotIn(s, blob)
        self.assertNotIn("SECRETARN", buf.getvalue())
        # master password reaches psql only through PGPASSWORD
        psql_envs = [c[1] for c in f.calls if c[0][0] == "psql"]
        self.assertTrue(all(e.get("PGPASSWORD") == MASTER_PW for e in psql_envs))
        self.assertFalse(any("PGPASSWORD" in c[1] for c in f.calls if c[0][0] == "aws"))
        for l in buf.getvalue().splitlines():
            self.assertIn(json.loads(l)["level"], {"DEBUG", "INFO", "WARN", "ERROR"})

    def test_workdir_removed_and_tunnel_closed_after_psql_failure(self):
        f = Fake(psql_rc=3)
        popen = FakePopen()
        seen = {}
        orig = dbb._workdir

        def spy(*args):
            d = orig(*args)
            seen["d"] = d
            return d
        dbb._workdir = spy
        try:
            with self.assertRaises(dbb.BootstrapError):
                run(f, popen=popen)
        finally:
            dbb._workdir = orig
        self.assertFalse(os.path.exists(seen["d"]))
        self.assertTrue(popen.created[0].terminated)

    def test_secret_stored_before_role_creation_for_new_roles(self):
        order = []

        class Ordered(Fake):
            def __call__(self, argv, env, stdin_text=None):
                if argv[0] == "psql" and "-f" in argv:
                    order.append("psql")
                if argv[0] == "aws" and "put-secret-value" in argv:
                    order.append("put")
                return super().__call__(argv, env, stdin_text)
        run(Ordered())
        self.assertLess(order.index("put"), order.index("psql"))

    def test_missing_placeholder_secret_is_created(self):
        f = Fake(missing_secret=True)
        rc, _ = run(f)
        self.assertEqual(rc, 0)
        self.assertEqual(len(f.stored), 29)

    def test_dev_is_refused(self):
        with self.assertRaises(dbb.BootstrapError):
            dbb.run_db_bootstrap(environments.ENVIRONMENTS["dev"], {}, str(REPO_ROOT), runner=Fake())

    def test_rotate_flag_default_off_in_cli(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location("sumak_cli_dbb", REPO_ROOT / "scripts/sumak/cli.py")
        cli = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = cli
        spec.loader.exec_module(cli)
        captured = {}
        cli._run_private = lambda kind, env, cred, opts, runner=None: captured.update(kind=kind, rotate=opts.rotate) or 0
        cli.main(["db-bootstrap", "qa"])
        self.assertEqual(captured, {"kind": "db", "rotate": False})
        cli.main(["db-bootstrap", "qa", "--rotate"])
        self.assertTrue(captured["rotate"])


if __name__ == "__main__":
    unittest.main()
