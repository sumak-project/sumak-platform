"""Unit tests for scripts/sumak/cli.py (SCRUM-178 slice 1).

unittest, fake AWS runner, no network.
"""
from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import os
import stat
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_sumak_access import use_private_runtime_dir  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[1]
SCRIPT = REPO_ROOT / "scripts/sumak/cli.py"
sys.dont_write_bytecode = True
SPEC = importlib.util.spec_from_file_location("sumak_cli", SCRIPT)
cli = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = cli
SPEC.loader.exec_module(cli)

DEV_ACCOUNT = "111111111111"
INTEGRATION_ACCOUNT = "222222222222"
DEV_ACCESS_KEY = "AKIAEXAMPLEDEVKEY01"
DEV_SECRET_KEY = "dev-secret-access-key-EXAMPLE"
DEV_SESSION_TOKEN = "dev-session-token-EXAMPLE"
INTEGRATION_ACCESS_KEY = "ASIAEXAMPLEINTEGRATION"
INTEGRATION_SECRET_KEY = "integration-secret-access-key-EXAMPLE"
INTEGRATION_SESSION_TOKEN = "integration-session-token-EXAMPLE"
TELEGRAM_BOT_TOKEN = "telegram-bot-token-EXAMPLE"
TELEGRAM_CHAT_ID = "telegram-chat-id-EXAMPLE"

SECRETS = [
    DEV_ACCESS_KEY,
    DEV_SECRET_KEY,
    DEV_SESSION_TOKEN,
    INTEGRATION_ACCESS_KEY,
    INTEGRATION_SECRET_KEY,
    INTEGRATION_SESSION_TOKEN,
    TELEGRAM_BOT_TOKEN,
    TELEGRAM_CHAT_ID,
]

READ_ONLY_OPERATIONS = {
    "sts get-caller-identity",
    "iam get-instance-profile",
    "iam list-roles",
    "ec2 describe-vpcs",
    "s3api head-bucket",
}


def base_entries() -> dict:
    return {
        "SUMAK_DEV_AWS_ACCOUNT_ID": DEV_ACCOUNT,
        "SUMAK_DEV_AWS_ACCESS_KEY_ID": DEV_ACCESS_KEY,
        "SUMAK_DEV_AWS_SECRET_ACCESS_KEY": DEV_SECRET_KEY,
        "SUMAK_DEV_AWS_SESSION_TOKEN": "",  # non-ASIA key: empty allowed
        "SUMAK_DEV_INTEGRATION_AWS_ACCOUNT_ID": INTEGRATION_ACCOUNT,
        "SUMAK_DEV_INTEGRATION_AWS_ACCESS_KEY_ID": INTEGRATION_ACCESS_KEY,
        "SUMAK_DEV_INTEGRATION_AWS_SECRET_ACCESS_KEY": INTEGRATION_SECRET_KEY,
        "SUMAK_DEV_INTEGRATION_AWS_SESSION_TOKEN": INTEGRATION_SESSION_TOKEN,
        "SUMAK_DEV_TELEGRAM_BOT_TOKEN": TELEGRAM_BOT_TOKEN,
        "SUMAK_DEV_TELEGRAM_CHAT_ID": TELEGRAM_CHAT_ID,
    }


def credentials_text(entries: dict) -> str:
    return "".join(f"{key}={value}\n" for key, value in entries.items())


class FakeAws:
    """Fake AWS CLI runner. No network. Records every call."""

    def __init__(self):
        self.calls = []  # list of (argv, env)
        self.accounts = {
            "sumak-dev": DEV_ACCOUNT,
            "sumak-dev-integration": INTEGRATION_ACCOUNT,
        }
        self.fail_operations = set()  # "service op" -> returncode 1
        self.fail_sts_profiles = set()
        self.instance_profile_ok = True
        self.roles = [
            {"RoleName": "some-role"},
            {"RoleName": "my-LabEksClusterRole-extra"},
            {"RoleName": "LabEksNodeRole"},
        ]
        self.vpcs = [{"VpcId": "vpc-123", "IsDefault": True}]
        self.bucket_exists = True
        self.seen_private_files = []  # (path, mode, content)

    def __call__(self, argv, env):
        argv = list(argv)
        self.calls.append((argv, dict(env)))
        profile = argv[argv.index("--profile") + 1]
        marker = argv.index("json")
        service = argv[marker + 1]
        operation = argv[marker + 2]
        op_key = service + " " + operation

        for file_key in ("AWS_CONFIG_FILE", "AWS_SHARED_CREDENTIALS_FILE"):
            path = env[file_key]
            mode = stat.S_IMODE(os.stat(path).st_mode)
            with open(path, "r", encoding="utf-8") as handle:
                content = handle.read()
            self.seen_private_files.append((path, mode, content))

        def result(code=0, stdout="", stderr=""):
            return cli.AwsResult(code, stdout, stderr)

        if op_key in self.fail_operations:
            return result(1, "", "faked failure (stderr must not be relayed)")
        if op_key == "sts get-caller-identity":
            if profile in self.fail_sts_profiles:
                return result(255, "", "simulated auth failure")
            return result(0, json.dumps({
                "UserId": "AIDAEXAMPLE",
                "Account": self.accounts[profile],
                "Arn": "arn:aws:iam::" + self.accounts[profile] + ":user/example",
            }))
        if op_key == "iam get-instance-profile":
            if not self.instance_profile_ok:
                return result(1, "", "NoSuchEntity")
            return result(0, json.dumps({"InstanceProfile": {"InstanceProfileName": "LabInstanceProfile"}}))
        if op_key == "iam list-roles":
            return result(0, json.dumps({"Roles": self.roles}))
        if op_key == "ec2 describe-vpcs":
            return result(0, json.dumps({"Vpcs": self.vpcs}))
        if op_key == "s3api head-bucket":
            return result(0 if self.bucket_exists else 1)
        return result(1, "", "unexpected operation " + op_key)

    def operations(self):
        out = []
        for argv, _ in self.calls:
            marker = argv.index("json")
            out.append(argv[marker + 1] + " " + argv[marker + 2])
        return out


class NoInstanceProfile(FakeAws):
    def __init__(self, fail_profile):
        super().__init__()
        self.fail_profile = fail_profile

    def __call__(self, argv, env):
        if (argv[argv.index("--profile") + 1] == self.fail_profile
                and "get-instance-profile" in argv):
            self.calls.append((list(argv), dict(env)))
            return cli.AwsResult(1, "", "NoSuchEntity")
        return super().__call__(argv, env)


class NoRolesIntegration(FakeAws):
    def __call__(self, argv, env):
        profile = argv[argv.index("--profile") + 1]
        marker = argv.index("json")
        if (profile == "sumak-dev-integration" and argv[marker + 1] == "iam"
                and argv[marker + 2] == "list-roles"):
            self.calls.append((list(argv), dict(env)))
            return cli.AwsResult(1, "", "list-roles must not be called in integration")
        return super().__call__(argv, env)


class SumakCliTestBase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.credentials_file = Path(self.tmp.name) / "credentials.env"
        self.credentials_file.write_text(credentials_text(base_entries()), encoding="utf-8")

    def write_credentials(self, entries):
        self.credentials_file.write_text(credentials_text(entries), encoding="utf-8")
        return self.credentials_file

    def run_check(self, runner, emitted, env=None):
        return cli.run_check(
            "dev",
            self.credentials_file,
            runner=runner,
            base_env={"PATH": os.environ.get("PATH", "/usr/bin:/bin")} if env is None else env,
            emit=emitted.append,
        )


class CredentialsParsingTest(unittest.TestCase):
    def test_valid_file_has_exactly_the_ten_required_keys(self):
        entries = cli.parse_credentials_text(credentials_text(base_entries()), "test")
        self.assertEqual(set(entries), set(cli.REQUIRED_KEYS))
        self.assertEqual(len(cli.REQUIRED_KEYS), 10)
        self.assertEqual(
            sorted(cli.REQUIRED_KEYS),
            sorted([
                "SUMAK_DEV_AWS_ACCOUNT_ID", "SUMAK_DEV_AWS_ACCESS_KEY_ID",
                "SUMAK_DEV_AWS_SECRET_ACCESS_KEY", "SUMAK_DEV_AWS_SESSION_TOKEN",
                "SUMAK_DEV_INTEGRATION_AWS_ACCOUNT_ID", "SUMAK_DEV_INTEGRATION_AWS_ACCESS_KEY_ID",
                "SUMAK_DEV_INTEGRATION_AWS_SECRET_ACCESS_KEY", "SUMAK_DEV_INTEGRATION_AWS_SESSION_TOKEN",
                "SUMAK_DEV_TELEGRAM_BOT_TOKEN", "SUMAK_DEV_TELEGRAM_CHAT_ID",
            ]),
        )

    def test_credentials_example_has_all_keys_empty(self):
        example = (REPO_ROOT / "credentials.example").read_text(encoding="utf-8")
        entries = cli.parse_credentials_text(example, "credentials.example")
        self.assertEqual(set(entries), set(cli.REQUIRED_KEYS))
        for key, value in entries.items():
            self.assertEqual(value, "", key)

    def test_unknown_key_rejected(self):
        text = credentials_text(base_entries()) + "SUMAK_DEV_EXTRA=x\n"
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.parse_credentials_text(text, "test")
        self.assertIn("unknown key", str(ctx.exception))

    def test_duplicate_key_rejected(self):
        text = credentials_text(base_entries()) + "SUMAK_DEV_TELEGRAM_CHAT_ID=again\n"
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.parse_credentials_text(text, "test")
        self.assertIn("duplicate key", str(ctx.exception))

    def test_missing_key_rejected(self):
        entries = base_entries()
        removed = entries.pop("SUMAK_DEV_AWS_SESSION_TOKEN")
        self.assertEqual(removed, "")
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.parse_credentials_text(credentials_text(entries), "test")
        self.assertIn("missing key", str(ctx.exception))
        self.assertIn("SUMAK_DEV_AWS_SESSION_TOKEN", str(ctx.exception))

    def test_never_sourced_or_evaluated(self):
        sentinel = Path(tempfile.mkdtemp()) / "pwned"
        entries = base_entries()
        entries["SUMAK_DEV_TELEGRAM_CHAT_ID"] = f"$(touch {sentinel});`touch {sentinel}`"
        entries["SUMAK_DEV_TELEGRAM_BOT_TOKEN"] = "$HOME 'x' \"y\" ; rm -rf /"
        text = credentials_text(entries)
        parsed = cli.parse_credentials_text(text, "test")
        self.assertFalse(sentinel.exists())
        self.assertEqual(parsed["SUMAK_DEV_TELEGRAM_CHAT_ID"], entries["SUMAK_DEV_TELEGRAM_CHAT_ID"])
        self.assertEqual(parsed["SUMAK_DEV_TELEGRAM_BOT_TOKEN"], entries["SUMAK_DEV_TELEGRAM_BOT_TOKEN"])

    def test_line_without_equals_rejected_without_echoing_line(self):
        text = credentials_text(base_entries()) + "SECRETLOOKINGGARBAGE no equals here\n"
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.parse_credentials_text(text, "test")
        self.assertNotIn("SECRETLOOKINGGARBAGE", str(ctx.exception))

    def test_invalid_key_name_rejected(self):
        text = credentials_text(base_entries()) + "BAD KEY=x\n"
        with self.assertRaises(cli.CredentialsError):
            cli.parse_credentials_text(text, "test")

    def test_blank_lines_and_whole_line_comments_ok_crlf_ok(self):
        text = "# comment\n\n" + credentials_text(base_entries()).replace("\n", "\r\n")
        entries = cli.parse_credentials_text(text, "test")
        self.assertEqual(set(entries), set(cli.REQUIRED_KEYS))

    def test_error_messages_never_contain_values(self):
        entries = base_entries()
        entries["SUMAK_DEV_TELEGRAM_CHAT_ID"] = TELEGRAM_CHAT_ID
        text = credentials_text(entries) + "SUMAK_DEV_TELEGRAM_CHAT_ID=" + TELEGRAM_CHAT_ID + "\n"
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.parse_credentials_text(text, "test")
        self.assertNotIn(TELEGRAM_CHAT_ID, str(ctx.exception))


class CredentialsValidationTest(SumakCliTestBase):
    def test_asia_access_key_requires_session_token(self):
        entries = base_entries()
        entries["SUMAK_DEV_AWS_ACCESS_KEY_ID"] = "ASIAEXAMPLEDEVKEY0001"
        entries["SUMAK_DEV_AWS_SESSION_TOKEN"] = ""
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.load_credentials(self.write_credentials(entries))
        self.assertIn("ASIA", str(ctx.exception))

    def test_asia_access_key_with_session_token_ok(self):
        entries = base_entries()
        entries["SUMAK_DEV_AWS_ACCESS_KEY_ID"] = "ASIAEXAMPLEDEVKEY0001"
        entries["SUMAK_DEV_AWS_SESSION_TOKEN"] = DEV_SESSION_TOKEN
        creds = cli.load_credentials(self.write_credentials(entries))
        self.assertEqual(creds.dev.session_token, DEV_SESSION_TOKEN)

    def test_non_asia_access_key_allows_empty_session_token(self):
        creds = cli.load_credentials(self.write_credentials(base_entries()))
        self.assertEqual(creds.dev.session_token, "")

    def test_two_account_ids_must_differ(self):
        entries = base_entries()
        entries["SUMAK_DEV_INTEGRATION_AWS_ACCOUNT_ID"] = entries["SUMAK_DEV_AWS_ACCOUNT_ID"]
        with self.assertRaises(cli.CredentialsError) as ctx:
            cli.load_credentials(self.write_credentials(entries))
        self.assertIn("must differ", str(ctx.exception))

    def test_telegram_values_required(self):
        for key in ("SUMAK_DEV_TELEGRAM_BOT_TOKEN", "SUMAK_DEV_TELEGRAM_CHAT_ID"):
            with self.subTest(key=key):
                entries = base_entries()
                entries[key] = ""
                with self.assertRaises(cli.CredentialsError):
                    cli.load_credentials(self.write_credentials(entries))

    def test_empty_account_id_rejected(self):
        entries = base_entries()
        entries["SUMAK_DEV_AWS_ACCOUNT_ID"] = ""
        with self.assertRaises(cli.CredentialsError):
            cli.load_credentials(self.write_credentials(entries))

    def test_missing_credentials_file_rejected(self):
        with self.assertRaises(cli.CredentialsError):
            cli.load_credentials(Path(self.tmp.name) / "nope.env")


class AwsWiringTest(SumakCliTestBase):
    def test_qa_instance_profile_failure_is_sanitized_and_non_qa_diagnostic_unchanged(self):
        qa = "qa-secret-marker"
        cases = (
            ("(AccessDenied) " + qa, "AccessDenied"),
            ("(NoSuchEntity) " + qa, "instance profile not found"),
            ("freeform failure: " + qa, "unable to verify"),
        )
        for stderr, expected in cases:
            with self.subTest(stderr=stderr):
                runner = lambda *_: cli.AwsResult(1, "", stderr)
                emitted = []
                with self.assertRaises(cli.CheckError) as ctx:
                    cli._preflight(runner, {}, "sumak-qa", QA_ACCOUNT, emitted.append, is_dev=False)
                output = str(ctx.exception) + "\n".join(emitted)
                self.assertIn(expected, output)
                self.assertNotIn(stderr, output)
                self.assertNotIn(qa, output)

        for profile, account in (("sumak-dev", DEV_ACCOUNT), ("sumak-prod-core", PROD_ACCOUNT)):
            with self.subTest(profile=profile):
                stderr = "non-QA synthetic detail " + qa
                with self.assertRaises(cli.CheckError) as ctx:
                    cli._preflight(lambda *_: cli.AwsResult(1, "", stderr), {}, profile, account,
                                   lambda _: None, is_dev=False)
                self.assertIn("instance profile not found", str(ctx.exception))
                self.assertNotIn(stderr, str(ctx.exception))
                self.assertNotIn(qa, str(ctx.exception))

    def test_full_check_success_order_and_read_only(self):
        runner = FakeAws()
        emitted = []
        self.assertEqual(self.run_check(runner, emitted), 0)
        ops = runner.operations()
        # FIRST both STS verifications, in order, before anything else.
        self.assertEqual(ops[:2], ["sts get-caller-identity", "sts get-caller-identity"])
        self.assertEqual(ops[0], "sts get-caller-identity")
        profiles = [argv[argv.index("--profile") + 1] for argv, _ in runner.calls]
        self.assertEqual(profiles[:2], ["sumak-dev", "sumak-dev-integration"])
        # Only read-only operations.
        self.assertTrue(set(ops) <= READ_ONLY_OPERATIONS, ops)
        # No secret in any command argument.
        argv_blob = json.dumps([argv for argv, _ in runner.calls])
        for secret in SECRETS:
            self.assertNotIn(secret, argv_blob)
        # No secret in any environment passed to the runner.
        env_blob = json.dumps([env for _, env in runner.calls])
        for secret in SECRETS:
            self.assertNotIn(secret, env_blob)
        # No secret in emitted output.
        out = "\n".join(emitted)
        for secret in SECRETS:
            self.assertNotIn(secret, out)
        self.assertTrue(emitted[-1].endswith("OK"))

    def test_both_accounts_verified_before_any_other_call(self):
        runner = FakeAws()
        emitted = []
        self.run_check(runner, emitted)
        ops = runner.operations()
        first_non_sts = next(i for i, op in enumerate(ops) if op != "sts get-caller-identity")
        self.assertEqual(ops[:first_non_sts], ["sts get-caller-identity"] * first_non_sts)
        self.assertGreaterEqual(first_non_sts, 2)

    def test_sts_failure_stops_before_any_other_call(self):
        runner = FakeAws()
        runner.fail_sts_profiles = {"sumak-dev-integration"}
        with self.assertRaises(cli.CheckError):
            self.run_check(runner, [])
        ops = runner.operations()
        self.assertEqual(ops, ["sts get-caller-identity", "sts get-caller-identity"])

    def test_sts_failure_on_first_account_stops_immediately(self):
        runner = FakeAws()
        runner.fail_sts_profiles = {"sumak-dev"}
        with self.assertRaises(cli.CheckError):
            self.run_check(runner, [])
        self.assertEqual(runner.operations(), ["sts get-caller-identity"])

    def test_account_mismatch_is_failure(self):
        runner = FakeAws()
        runner.accounts["sumak-dev"] = "999999999999"
        with self.assertRaises(cli.CheckError) as ctx:
            self.run_check(runner, [])
        self.assertIn("mismatch", str(ctx.exception))
        self.assertEqual(runner.operations(), ["sts get-caller-identity"])

    def test_sts_invalid_json_is_failure(self):
        class BadJson(FakeAws):
            def __call__(self, argv, env):
                self.calls.append((list(argv), dict(env)))
                return cli.AwsResult(0, "not json", "")
        with self.assertRaises(cli.CheckError):
            self.run_check(BadJson(), [])

    def test_lab_instance_profile_required_in_both(self):
        for profile in ("sumak-dev", "sumak-dev-integration"):
            with self.subTest(profile=profile):
                runner = NoInstanceProfile(profile)
                with self.assertRaises(cli.CheckError) as ctx:
                    self.run_check(runner, [])
                self.assertIn("LabInstanceProfile", str(ctx.exception))

    def test_lab_instance_profile_checked_in_both(self):
        runner = FakeAws()
        self.run_check(runner, [])
        ip_calls = [argv for argv, _ in runner.calls if "get-instance-profile" in argv]
        self.assertEqual(len(ip_calls), 2)
        self.assertTrue(any("LabInstanceProfile" in argv for argv in ip_calls))
        profiles = {argv[argv.index("--profile") + 1] for argv in ip_calls}
        self.assertEqual(profiles, {"sumak-dev", "sumak-dev-integration"})

    def test_dev_eks_roles_must_exist_with_containing_names(self):
        runner = FakeAws()
        runner.roles = [{"RoleName": "unrelated"}]
        with self.assertRaises(cli.CheckError) as ctx:
            self.run_check(runner, [])
        self.assertIn("LabEksClusterRole", str(ctx.exception))

        runner = FakeAws()
        runner.roles = [{"RoleName": "x-LabEksClusterRole-y"}]
        with self.assertRaises(cli.CheckError) as ctx:
            self.run_check(runner, [])
        self.assertIn("LabEksNodeRole", str(ctx.exception))

    def test_dev_eks_roles_name_contains(self):
        runner = FakeAws()
        runner.roles = [
            {"RoleName": "prefix-LabEksClusterRole-suffix"},
            {"RoleName": "prefix-LabEksNodeRole-suffix"},
        ]
        self.run_check(runner, [])

    def test_dev_eks_roles_not_required_in_integration(self):
        # iam list-roles is only consulted in sumak-dev; integration never calls it.
        runner = NoRolesIntegration()
        self.run_check(runner, [])
        list_roles_profiles = {
            argv[argv.index("--profile") + 1]
            for argv, _ in runner.calls
            if argv[argv.index("json") + 1] == "iam" and argv[argv.index("json") + 2] == "list-roles"
        }
        self.assertEqual(list_roles_profiles, {"sumak-dev"})

    def test_integration_default_vpc_required(self):
        runner = FakeAws()
        runner.vpcs = [{"VpcId": "vpc-1", "IsDefault": False}]
        with self.assertRaises(cli.CheckError) as ctx:
            self.run_check(runner, [])
        self.assertIn("default VPC", str(ctx.exception))

        runner = FakeAws()
        runner.vpcs = []
        with self.assertRaises(cli.CheckError):
            self.run_check(runner, [])

    def test_tfstate_bucket_informational_only(self):
        for exists in (True, False):
            with self.subTest(exists=exists):
                runner = FakeAws()
                runner.bucket_exists = exists
                emitted = []
                self.assertEqual(self.run_check(runner, emitted), 0)
                info = [m for m in emitted if m.startswith("INFO")]
                self.assertEqual(len(info), 2)
                joined = "\n".join(info)
                self.assertIn("sumak-dev-tfstate-" + DEV_ACCOUNT + "-us-east-1", joined)
                self.assertIn("sumak-dev-integration-tfstate-" + INTEGRATION_ACCOUNT + "-us-east-1", joined)
                self.assertIn("exists" if exists else "does not exist", joined)

    def test_read_only_operations_only(self):
        runner = FakeAws()
        self.run_check(runner, [])
        for argv, _ in runner.calls:
            marker = argv.index("json")
            op = argv[marker + 1] + " " + argv[marker + 2]
            self.assertIn(op, READ_ONLY_OPERATIONS, op)

    def test_temporary_aws_files_mode_0600_profiles_region_cleanup(self):
        runner = FakeAws()
        self.run_check(runner, [])
        self.assertTrue(runner.seen_private_files)
        temp_paths = {path for path, _, _ in runner.seen_private_files}
        for path, mode, _ in runner.seen_private_files:
            self.assertEqual(mode, 0o600, path)
        # cleanup afterwards
        for path in temp_paths:
            self.assertFalse(os.path.exists(path), path)
        configs = [c for p, _, c in runner.seen_private_files if p.endswith("/config")]
        creds = [c for p, _, c in runner.seen_private_files if p.endswith("/credentials")]
        self.assertTrue(configs)
        self.assertTrue(creds)
        config = configs[0]
        self.assertIn("[profile sumak-dev]", config)
        self.assertIn("[profile sumak-dev-integration]", config)
        self.assertNotIn("[default]", config)
        self.assertEqual(config.count("[profile "), 2)
        self.assertIn("region = us-east-1", config)
        cred = creds[0]
        self.assertIn("[sumak-dev]", cred)
        self.assertIn("[sumak-dev-integration]", cred)
        self.assertNotIn("[default]", cred)
        self.assertEqual(cred.count("[sumak-dev"), 2)
        # dev has no session token line; integration does
        dev_section = cred.split("[sumak-dev-integration]")[0]
        self.assertNotIn("aws_session_token", dev_section)
        integration_section = cred.split("[sumak-dev-integration]")[1]
        self.assertIn("aws_session_token", integration_section)

    def test_region_us_east_1_on_every_call(self):
        runner = FakeAws()
        self.run_check(runner, [])
        for argv, env in runner.calls:
            self.assertEqual(argv[argv.index("--region") + 1], "us-east-1")
            self.assertEqual(env["AWS_REGION"], "us-east-1")
            self.assertEqual(env["AWS_DEFAULT_REGION"], "us-east-1")

    def test_preexisting_aws_env_stripped(self):
        runner = FakeAws()
        emitted = []
        env = {
            "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
            "AWS_ACCESS_KEY_ID": "LEAKED" + DEV_ACCESS_KEY,
            "AWS_SECRET_ACCESS_KEY": "LEAKED" + DEV_SECRET_KEY,
            "AWS_SESSION_TOKEN": "LEAKED" + DEV_SESSION_TOKEN,
            "AWS_PROFILE": "some-other-profile",
            "AWS_CONFIG_FILE": "/nonexistent",
            "AWS_SHARED_CREDENTIALS_FILE": "/nonexistent",
            "AWS_ACCOUNT_ID": DEV_ACCOUNT,
        }
        self.run_check(runner, emitted, env=env)
        for _, passed_env in runner.calls:
            self.assertNotEqual(passed_env.get("AWS_ACCESS_KEY_ID"), "LEAKED" + DEV_ACCESS_KEY)
            self.assertNotIn("AWS_SECRET_ACCESS_KEY", passed_env)
            self.assertNotIn("AWS_SESSION_TOKEN", passed_env)
            self.assertNotIn("AWS_PROFILE", passed_env)
            self.assertNotEqual(passed_env["AWS_CONFIG_FILE"], "/nonexistent")
            self.assertNotIn("AWS_ACCOUNT_ID", passed_env)
            self.assertTrue(passed_env["AWS_CONFIG_FILE"].endswith("/config"))
            self.assertTrue(passed_env["AWS_SHARED_CREDENTIALS_FILE"].endswith("/credentials"))

    def test_nonzero_exit_style_check_error_on_preflight_failure(self):
        runner = FakeAws()
        runner.instance_profile_ok = False
        with self.assertRaises(cli.CheckError):
            self.run_check(runner, [])

    def test_stderr_of_aws_is_not_relayed_or_printed(self):
        runner = FakeAws()
        runner.fail_operations = {"iam get-instance-profile"}
        emitted = []
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            with self.assertRaises(cli.CheckError) as ctx:
                self.run_check(runner, emitted)
        self.assertNotIn("faked failure", str(ctx.exception))
        self.assertNotIn("faked failure", stderr.getvalue())
        self.assertNotIn("must not be relayed", stderr.getvalue())

    def test_unknown_environment_rejected(self):
        runner = FakeAws()
        with self.assertRaises(cli.CheckError):
            cli.run_check("staging", self.credentials_file, runner=runner, base_env={}, emit=lambda m: None)
        self.assertEqual(runner.calls, [])

    def test_tempdir_removed_on_failure(self):
        runner = FakeAws()
        runner.fail_operations = {"iam list-roles"}
        with self.assertRaises(cli.CheckError):
            self.run_check(runner, [])
        tmpdirs = {path for path, _, _ in runner.seen_private_files}
        for path in tmpdirs:
            self.assertFalse(os.path.exists(path))


QA_ACCOUNT = "333333333333"
PROD_ACCOUNT = "444444444444"
ENV_ACCOUNTS = {"qa": QA_ACCOUNT, "prod": PROD_ACCOUNT}
ENV_PROFILES = {"qa": "sumak-qa", "prod": "sumak-prod-core"}


def env_entries(env: str, telegram: bool = False) -> dict:
    prefix = "SUMAK_" + env.upper()
    entries = {
        prefix + "_AWS_ACCOUNT_ID": ENV_ACCOUNTS[env],
        prefix + "_AWS_ACCESS_KEY_ID": "AKIAEXAMPLE" + env.upper() + "KEY01",
        prefix + "_AWS_SECRET_ACCESS_KEY": env + "-secret-access-key-EXAMPLE",
        prefix + "_AWS_SESSION_TOKEN": "",
    }
    if telegram:
        entries[prefix + "_TELEGRAM_BOT_TOKEN"] = env + "-telegram-token-EXAMPLE"
        entries[prefix + "_TELEGRAM_CHAT_ID"] = env + "-telegram-chat-EXAMPLE"
    return entries


class PerEnvironmentTest(SumakCliTestBase):
    def setUp(self):
        super().setUp()
        use_private_runtime_dir(self)

    def check_env(self, env, entries, runner=None):
        runner = runner or FakeAws()
        runner.accounts = {"sumak-dev": DEV_ACCOUNT, "sumak-dev-integration": INTEGRATION_ACCOUNT,
                           "sumak-qa": QA_ACCOUNT, "sumak-prod-core": PROD_ACCOUNT}
        emitted = []
        self.write_credentials(entries)
        code = cli.run_check(env, self.credentials_file, runner=runner,
                             base_env={"PATH": "/usr/bin"}, emit=emitted.append)
        return code, emitted, runner

    def test_registry_names_match_terraform(self):
        envs = cli.envs.ENVIRONMENTS
        self.assertEqual(set(envs), {"dev", "qa", "prod"})
        self.assertEqual(envs["dev"].state_bucket(DEV_ACCOUNT), "sumak-dev-tfstate-" + DEV_ACCOUNT + "-us-east-1")
        self.assertEqual(envs["qa"].state_bucket(QA_ACCOUNT), "sumak-qa-tfstate-" + QA_ACCOUNT + "-us-east-1")
        self.assertEqual(envs["prod"].state_bucket(PROD_ACCOUNT), "sumak-prod-tfstate-" + PROD_ACCOUNT + "-us-east-1")
        for name, account in (("dev", "sumak-dev"), ("qa", "sumak-qa"), ("prod", "sumak-prod-core")):
            self.assertTrue((REPO_ROOT / envs[name].account_dir_rel).is_dir(), name)
            self.assertEqual(envs[name].aws_profile, account)
        self.assertEqual([e.needs_integration_account for e in envs.values()], [True, False, False])
        self.assertEqual((envs["qa"].cluster_name, envs["qa"].bastion_name_tag), ("sumak-qa", "sumak-qa-bastion"))
        self.assertEqual((envs["prod"].cluster_name, envs["prod"].bastion_name_tag), ("sumak-prod", "sumak-prod-bastion"))

    def test_qa_only_file_works_for_qa_and_never_touches_dev(self):
        for env in ("qa", "prod"):
            with self.subTest(env=env):
                code, emitted, runner = self.check_env(env, env_entries(env))
                self.assertEqual(code, 0)
                profiles = {argv[argv.index("--profile") + 1] for argv, _ in runner.calls}
                self.assertEqual(profiles, {ENV_PROFILES[env]})
                self.assertIn("sumak check " + env + ": OK", emitted[-1])
                self.assertTrue(any("sumak-" + ("qa" if env == "qa" else "prod") + "-tfstate-" in m for m in emitted))

    def test_qa_file_fails_clearly_for_prod_and_dev(self):
        self.write_credentials(env_entries("qa"))
        for env, marker in (("prod", "SUMAK_PROD_AWS_ACCOUNT_ID"), ("dev", "SUMAK_DEV_AWS_ACCOUNT_ID")):
            with self.subTest(env=env):
                with self.assertRaises(cli.CredentialsError) as ctx:
                    cli.load_credentials(self.credentials_file, env)
                self.assertIn(marker, str(ctx.exception))
                self.assertIn("'" + env + "'", str(ctx.exception))

    def test_other_environment_keys_are_ignored_not_read(self):
        entries = base_entries()
        entries.update(env_entries("qa", telegram=True))
        creds = cli.load_credentials(self.write_credentials(entries), "dev")
        self.assertEqual(creds.account.account_id, DEV_ACCOUNT)
        self.assertNotIn("qa-secret-access-key-EXAMPLE", creds.secrets())
        qa = cli.load_credentials(self.credentials_file, "qa")
        self.assertIsNone(qa.integration)
        self.assertEqual(qa.account.account_id, QA_ACCOUNT)
        self.assertNotIn(DEV_SECRET_KEY, qa.secrets())

    def test_qa_prod_have_no_integration_keys_and_telegram_is_optional(self):
        for env in ("qa", "prod"):
            with self.subTest(env=env):
                creds = cli.load_credentials(self.write_credentials(env_entries(env)), env)
                self.assertEqual((creds.telegram_bot_token, creds.telegram_chat_id), ("", ""))
                with_tg = cli.load_credentials(self.write_credentials(env_entries(env, telegram=True)), env)
                self.assertTrue(with_tg.telegram_bot_token and with_tg.telegram_chat_id)
                half = env_entries(env, telegram=True)
                half["SUMAK_" + env.upper() + "_TELEGRAM_CHAT_ID"] = ""
                with self.assertRaises(cli.CredentialsError):
                    cli.load_credentials(self.write_credentials(half), env)
                # an integration key is not a key of this environment
                bad = env_entries(env)
                bad["SUMAK_" + env.upper() + "_INTEGRATION_AWS_ACCOUNT_ID"] = "1"
                with self.assertRaises(cli.CredentialsError):
                    cli.load_credentials(self.write_credentials(bad), env)

    def test_account_mismatch_names_the_right_profile(self):
        runner = FakeAws()
        runner.accounts = {"sumak-qa": "999999999999"}
        self.write_credentials(env_entries("qa"))
        with self.assertRaises(cli.CheckError) as ctx:
            cli.run_check("qa", self.credentials_file, runner=runner, base_env={}, emit=lambda m: None)
        self.assertIn("sumak-qa", str(ctx.exception))

    def test_aws_files_only_contain_the_environment_profile(self):
        code, _, runner = self.check_env("prod", env_entries("prod"))
        self.assertEqual(code, 0)
        content = runner.seen_private_files[0][2] + runner.seen_private_files[1][2]
        self.assertIn("[profile sumak-prod-core]", content)
        self.assertNotIn("sumak-dev", content)

    def test_unknown_environment_lists_supported(self):
        with self.assertRaises(cli.CheckError) as ctx:
            cli.run_check("staging", self.credentials_file, runner=FakeAws(), base_env={}, emit=lambda m: None)
        for name in ("dev", "qa", "prod"):
            self.assertIn(name, str(ctx.exception))

    def test_main_plan_unknown_environment_nonzero(self):
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = cli.main(["--credentials", str(self.credentials_file), "plan", "staging"])
        self.assertNotEqual(code, 0)
        self.assertIn("qa", stderr.getvalue())

    def test_main_check_prod_with_dev_only_file_fails_clearly(self):
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = cli.main(["--credentials", str(self.credentials_file), "check", "prod"])
        self.assertNotEqual(code, 0)
        self.assertIn("SUMAK_PROD_AWS_ACCOUNT_ID", stderr.getvalue())
        self.assertNotIn(DEV_SECRET_KEY, stderr.getvalue())

    def test_credentials_example_documents_every_environment(self):
        example = (REPO_ROOT / "credentials.example").read_text(encoding="utf-8")
        for prefix in ("SUMAK_QA_AWS_ACCOUNT_ID=", "SUMAK_PROD_AWS_SESSION_TOKEN="):
            self.assertIn("# " + prefix, example)

    def test_wrapper_rejects_unknown_environment_before_docker(self):
        import subprocess
        for command in ("check", "plan", "apply"):
            result = subprocess.run([str(REPO_ROOT / "sumak"), command, "staging"], capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("<dev|qa|prod>", result.stderr)

    def test_wrapper_names_every_environment(self):
        source = (REPO_ROOT / "sumak").read_text(encoding="utf-8")
        self.assertIn("dev|qa|prod", source)


class CliMainTest(SumakCliTestBase):
    def test_up_rejects_dev_and_unknown_environment(self):
        for argv in (["up", "dev"], ["up", "anything"]):
            with self.subTest(argv=argv):
                stderr = io.StringIO()
                with contextlib.redirect_stderr(stderr), contextlib.redirect_stdout(io.StringIO()):
                    code = cli.main(argv)
                self.assertNotEqual(code, 0)
                self.assertTrue("qa or prod" in stderr.getvalue() or "unknown environment" in stderr.getvalue())

    def test_unknown_command_nonzero(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as ctx:
                cli.main(["frobnicate"])
        self.assertNotEqual(ctx.exception.code, 0)

    def test_check_requires_environment(self):
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as ctx:
                cli.main(["check"])
        self.assertNotEqual(ctx.exception.code, 0)

    def test_check_unknown_environment_nonzero(self):
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = cli.main(["--credentials", str(self.credentials_file), "check", "staging"])
        self.assertNotEqual(code, 0)

    def test_check_dev_missing_credentials_nonzero(self):
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = cli.main(["--credentials", str(Path(self.tmp.name) / "absent.env"), "check", "dev"])
        self.assertNotEqual(code, 0)
        self.assertNotIn(DEV_SECRET_KEY, stderr.getvalue())

    def test_credentials_example_not_usable_directly(self):
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = cli.main(["--credentials", str(REPO_ROOT / "credentials.example"), "check", "dev"])
        self.assertNotEqual(code, 0)


class SumakWrapperTest(unittest.TestCase):
    def test_sumak_is_executable_bash(self):
        script = (REPO_ROOT / "sumak").read_text(encoding="utf-8")
        self.assertTrue(script.startswith("#!"), script[:20])
        self.assertIn("bash", script.splitlines()[0])
        mode = (REPO_ROOT / "sumak").stat().st_mode
        self.assertTrue(mode & stat.S_IXUSR, "sumak must be executable")

    def test_sumak_up_requires_environment(self):
        import subprocess
        result = subprocess.run(
            [str(REPO_ROOT / "sumak"), "up"],
            capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("usage", result.stderr.lower())

    def test_sumak_requires_only_git_and_docker_and_readonly_repo(self):
        source = (REPO_ROOT / "sumak").read_text(encoding="utf-8")
        self.assertIn("infra/tools/Dockerfile", source)
        self.assertIn(":ro", source)  # repo mounted read-only
        self.assertIn("mktemp -d", source)  # HOME on writable tmp
        self.assertIn("--user", source)  # host uid
        self.assertNotIn("AWS_ACCESS_KEY_ID", source)
        self.assertNotIn("AWS_SECRET_ACCESS_KEY", source)


class ToolsImageTest(unittest.TestCase):
    def test_dockerfile_pinned_tag_and_digest(self):
        dockerfile = (REPO_ROOT / "infra/tools/Dockerfile").read_text(encoding="utf-8")
        self.assertIn("hashicorp/terraform:1.17.2@sha256:", dockerfile)
        self.assertIn("amazon/aws-cli:", dockerfile)
        self.assertIn("@sha256:", dockerfile)
        self.assertIn("COPY --from=hashicorp/terraform", dockerfile)
        self.assertIn("1.17.2", dockerfile)
        # base image pinned by tag AND digest
        from_line = next(l for l in dockerfile.splitlines() if l.startswith("FROM "))
        self.assertRegex(from_line, r"FROM \S+:\S+@sha256:[0-9a-f]{64}")

    def test_readme_says_only_check_up_not_run(self):
        readme = (REPO_ROOT / "infra/tools/README.md").read_text(encoding="utf-8")
        self.assertIn("check", readme)
        self.assertTrue("NOT IMPLEMENTED" in readme or "not implemented" in readme.lower())
        self.assertTrue("NOT_RUN" in readme or "not implemented" in readme.lower())

    def test_cli_stdlib_only_py39_safe(self):
        source = (REPO_ROOT / "scripts/sumak/cli.py").read_text(encoding="utf-8")
        for forbidden in ("boto3", "botocore", "requests", "yaml"):
            self.assertNotIn("import " + forbidden, source)


class IgnoreListsTest(unittest.TestCase):
    def test_credentials_env_and_sumak_ignored(self):
        for name in (".gitignore", ".dockerignore"):
            with self.subTest(name=name):
                text = (REPO_ROOT / name).read_text(encoding="utf-8")
                lines = {line.strip() for line in text.splitlines()}
                self.assertIn("credentials.env", lines)
                self.assertTrue({".sumak/", ".sumak"} & lines, lines)

    def test_credentials_example_not_ignored(self):
        text = (REPO_ROOT / ".gitignore").read_text(encoding="utf-8")
        self.assertNotRegex(text, r"(?m)^!?credentials\.example\s*$")


if __name__ == "__main__":
    unittest.main()
