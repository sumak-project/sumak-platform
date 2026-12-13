"""Unit tests for scripts/sumak/db_bootstrap.py (SCRUM-289). subprocess/AWS fully mocked."""
from __future__ import annotations

import json
import logging
import io
import os
import re
import sys
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
import access  # noqa: E402
import db_bootstrap as dbb  # noqa: E402
import environments  # noqa: E402
sys.path.insert(0, str(REPO_ROOT / "tests"))
from test_sumak_access import FakePopen, MASTER_ARN  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
MASTER_PW = "master-PASSWORD-xyz"
TUNNEL = dict(popen=None, port_factory=lambda: 46000, probe=lambda p: True, sleep=lambda s: None)


class Fake:
    """Records calls; captures file contents handed over by path while they still exist."""

    def __init__(self, existing=(), psql_rc=0, missing_secret=False):
        self.calls, self.existing, self.psql_rc, self.missing_secret = [], list(existing), psql_rc, missing_secret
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
    def test_all_four_services_handled(self):
        f = Fake()
        rc, _ = run(f)
        self.assertEqual(rc, 0)
        for svc in ("identity", "config", "citizen", "notification"):
            for kind in ("migration", "runtime"):
                self.assertIn("rds-core-qa/%s-%s" % (svc, kind), f.stored)
                self.assertIn("CREATE ROLE %s_%s" % (svc, kind) if False else "'%s_%s'" % (svc, kind), f.sql)
            self.assertIn("CREATE DATABASE sumak_" + svc, f.sql)
            self.assertIn(svc + "_owner", f.sql)
        self.assertEqual(len(f.stored), 8)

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
        f = Fake(existing=dbb.role_names())
        kwargs = dict(TUNNEL, popen=FakePopen())
        rc = dbb.run_db_bootstrap(prod, {}, str(REPO_ROOT), rotate=True, runner=f,
                                  emit=lambda _: None, **kwargs)
        self.assertEqual(rc, 0)
        self.assertEqual(len(f.stored), 6)
        self.assertEqual(f.sql.count("ALTER ROLE"), 6)
        self.assertEqual({name.split("/")[-1] for name in f.stored},
                         {f"{svc}-{kind}" for svc in ("identity", "config", "citizen")
                          for kind in ("migration", "runtime")})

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
        self.assertEqual(len(f.stored), 6)

    def test_rotate_only_when_requested(self):
        existing = dbb.role_names()
        f = Fake(existing=existing)
        run(f, rotate=True)
        self.assertEqual(len(f.stored), 8)
        self.assertEqual(f.sql.count("ALTER ROLE"), 8)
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

        def spy():
            d = orig()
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
        self.assertEqual(len(f.stored), 8)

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
