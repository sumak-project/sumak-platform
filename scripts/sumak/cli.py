#!/usr/bin/env python3
"""SUMAK operator CLI (SCRUM-178, slice 1 of `sumak up dev`).

Only `check dev` is implemented. It parses credentials.env as plain
KEY=VALUE (never sourced/evaluated; unknown, duplicate, or missing keys
are rejected), materializes a temporary AWS config/credentials pair
(mode 0600; profiles `sumak-dev` and `sumak-dev-integration`; region
us-east-1), verifies BOTH AWS accounts with `sts get-caller-identity`
against the declared account IDs first, then runs read-only preflight
checks. Only read-only AWS calls are made. No secret is ever printed,
logged, or passed in command arguments. `up` is not implemented yet.

Python >= 3.9, standard library only.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from typing import Callable, Dict, List, NamedTuple, Optional, Sequence

PROG = "sumak"
REGION = "us-east-1"

DEV_PROFILE = "sumak-dev"
INTEGRATION_PROFILE = "sumak-dev-integration"
PROFILES = (DEV_PROFILE, INTEGRATION_PROFILE)

PREFIX_DEV = "SUMAK_DEV"
PREFIX_INTEGRATION = "SUMAK_DEV_INTEGRATION"

KEY_ACCOUNT_ID = "AWS_ACCOUNT_ID"
KEY_ACCESS_KEY_ID = "AWS_ACCESS_KEY_ID"
KEY_SECRET_ACCESS_KEY = "AWS_SECRET_ACCESS_KEY"
KEY_SESSION_TOKEN = "AWS_SESSION_TOKEN"

TELEGRAM_BOT_TOKEN_KEY = "SUMAK_DEV_TELEGRAM_BOT_TOKEN"
TELEGRAM_CHAT_ID_KEY = "SUMAK_DEV_TELEGRAM_CHAT_ID"

LAB_INSTANCE_PROFILE = "LabInstanceProfile"
LAB_EKS_CLUSTER_ROLE = "LabEksClusterRole"
LAB_EKS_NODE_ROLE = "LabEksNodeRole"

KEY_NAME_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*\Z")

UP_NOT_IMPLEMENTED = (
    "'up' is not implemented yet; slice 1 provides only '"
    + PROG + " check dev' (up is NOT_RUN)"
)

# Only read-only AWS operations are ever invoked.
READ_ONLY_AWS_OPERATIONS = (
    "sts get-caller-identity",
    "iam get-instance-profile",
    "iam list-roles",
    "ec2 describe-vpcs",
    "s3api head-bucket",
)


class CredentialsError(Exception):
    """credentials.env is missing, malformed, or fails validation."""


class CheckError(Exception):
    """A preflight verification failed."""


class AccountCredentials(NamedTuple):
    account_id: str
    access_key_id: str
    secret_access_key: str
    session_token: str


class Credentials(NamedTuple):
    dev: AccountCredentials
    integration: AccountCredentials
    telegram_bot_token: str
    telegram_chat_id: str

    def secrets(self) -> List[str]:
        values: List[str] = []
        for account in (self.dev, self.integration):
            values.extend(
                [account.access_key_id, account.secret_access_key, account.session_token]
            )
        values.extend([self.telegram_bot_token, self.telegram_chat_id])
        return [v for v in values if v]


class AwsResult(NamedTuple):
    returncode: int
    stdout: str
    stderr: str


# runner(argv, env) -> AwsResult; argv never contains secrets.
AwsRunner = Callable[[List[str], Dict[str, str]], AwsResult]

Reporter = Callable[[str], None]


def _required_keys() -> List[str]:
    keys: List[str] = []
    for prefix in (PREFIX_DEV, PREFIX_INTEGRATION):
        for suffix in (KEY_ACCOUNT_ID, KEY_ACCESS_KEY_ID, KEY_SECRET_ACCESS_KEY, KEY_SESSION_TOKEN):
            keys.append(prefix + "_" + suffix)
    keys.extend([TELEGRAM_BOT_TOKEN_KEY, TELEGRAM_CHAT_ID_KEY])
    return keys


REQUIRED_KEYS = tuple(_required_keys())
REQUIRED_KEY_SET = frozenset(REQUIRED_KEYS)


def parse_credentials_text(text: str, source: str) -> Dict[str, str]:
    """Parse plain KEY=VALUE lines. Never source/eval. Reject unknown,
    duplicate, or missing keys. Values are verbatim; no quote stripping."""
    if "\x00" in text:
        raise CredentialsError(source + ": NUL byte is not allowed")
    entries: Dict[str, str] = {}
    for lineno, raw_line in enumerate(text.split("\n"), start=1):
        line = raw_line[:-1] if raw_line.endswith("\r") else raw_line
        if line == "":
            continue
        if line.startswith("#"):
            continue  # whole-line comment
        if line[0] in (" ", "\t"):
            raise CredentialsError(
                source + ": line " + str(lineno) + ": unexpected leading whitespace"
            )
        if "=" not in line:
            raise CredentialsError(
                source + ": line " + str(lineno) + ": expected KEY=VALUE"
            )
        key, _, value = line.partition("=")
        if not KEY_NAME_RE.match(key):
            raise CredentialsError(
                source + ": line " + str(lineno) + ": invalid key name"
            )
        if key not in REQUIRED_KEY_SET:
            # Do not echo the key name: it may itself contain secret material.
            raise CredentialsError(source + ": line " + str(lineno) + ": unknown key")
        if key in entries:
            raise CredentialsError(source + ": duplicate key: " + key)
        entries[key] = value
    missing = sorted(REQUIRED_KEY_SET - set(entries))
    if missing:
        raise CredentialsError(source + ": missing key(s): " + ", ".join(missing))
    return entries


def _account(entries: Dict[str, str], prefix: str) -> AccountCredentials:
    account_id = entries[prefix + "_" + KEY_ACCOUNT_ID]
    access_key_id = entries[prefix + "_" + KEY_ACCESS_KEY_ID]
    secret_access_key = entries[prefix + "_" + KEY_SECRET_ACCESS_KEY]
    session_token = entries[prefix + "_" + KEY_SESSION_TOKEN]
    if account_id == "":
        raise CredentialsError(prefix + "_" + KEY_ACCOUNT_ID + " must not be empty")
    if access_key_id == "":
        raise CredentialsError(prefix + "_" + KEY_ACCESS_KEY_ID + " must not be empty")
    if secret_access_key == "":
        raise CredentialsError(prefix + "_" + KEY_SECRET_ACCESS_KEY + " must not be empty")
    if access_key_id.startswith("ASIA") and session_token == "":
        raise CredentialsError(
            prefix + "_" + KEY_SESSION_TOKEN
            + " is required when the access key starts with ASIA"
        )
    return AccountCredentials(account_id, access_key_id, secret_access_key, session_token)


def load_credentials(path: os.PathLike) -> Credentials:
    path_str = os.fspath(path)
    try:
        with open(path_str, "r", encoding="utf-8") as handle:
            text = handle.read()
    except OSError as exc:
        raise CredentialsError(
            "cannot read credentials file " + path_str + ": " + (exc.strerror or "I/O error")
        )
    entries = parse_credentials_text(text, path_str)
    dev = _account(entries, PREFIX_DEV)
    integration = _account(entries, PREFIX_INTEGRATION)
    if dev.account_id == integration.account_id:
        raise CredentialsError(
            "the two account IDs must differ: "
            + PREFIX_DEV + "_" + KEY_ACCOUNT_ID + " vs "
            + PREFIX_INTEGRATION + "_" + KEY_ACCOUNT_ID
        )
    telegram_bot_token = entries[TELEGRAM_BOT_TOKEN_KEY]
    telegram_chat_id = entries[TELEGRAM_CHAT_ID_KEY]
    if telegram_bot_token == "":
        raise CredentialsError(TELEGRAM_BOT_TOKEN_KEY + " must not be empty (Telegram values required)")
    if telegram_chat_id == "":
        raise CredentialsError(TELEGRAM_CHAT_ID_KEY + " must not be empty (Telegram values required)")
    return Credentials(dev, integration, telegram_bot_token, telegram_chat_id)


def _write_private(path: str, content: str) -> None:
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        handle.write(content)
    os.chmod(path, 0o600)


def _aws_config_text() -> str:
    lines: List[str] = []
    for profile in PROFILES:
        lines.append("[profile " + profile + "]")
        lines.append("region = " + REGION)
        lines.append("output = json")
        lines.append("")
    return "\n".join(lines)


def _aws_credentials_text(credentials: Credentials) -> str:
    sections = ((DEV_PROFILE, credentials.dev), (INTEGRATION_PROFILE, credentials.integration))
    lines: List[str] = []
    for profile, account in sections:
        lines.append("[" + profile + "]")
        lines.append("aws_access_key_id = " + account.access_key_id)
        lines.append("aws_secret_access_key = " + account.secret_access_key)
        if account.session_token != "":
            lines.append("aws_session_token = " + account.session_token)
        lines.append("")
    return "\n".join(lines)


def _aws_env(config_path: str, credentials_path: str, base_env: Dict[str, str]) -> Dict[str, str]:
    env = {k: v for k, v in base_env.items() if not k.startswith("AWS_")}
    env["AWS_CONFIG_FILE"] = config_path
    env["AWS_SHARED_CREDENTIALS_FILE"] = credentials_path
    env["AWS_DEFAULT_REGION"] = REGION
    env["AWS_REGION"] = REGION
    env["AWS_PAGER"] = ""
    env["AWS_EC2_METADATA_DISABLED"] = "true"
    return env


def default_aws_runner(argv: List[str], env: Dict[str, str]) -> AwsResult:
    if shutil.which(argv[0], path=env.get("PATH", os.defpath)) is None:
        raise CheckError("required tool not found on PATH: " + argv[0])
    completed = subprocess.run(
        argv,
        env=env,
        stdin=subprocess.DEVNULL,
        capture_output=True,
        text=True,
        check=False,
    )
    return AwsResult(completed.returncode, completed.stdout or "", completed.stderr or "")


def _redact(message: str, secrets: Sequence[str]) -> str:
    for secret in secrets:
        if secret:
            message = message.replace(secret, "[REDACTED]")
    return message


def _aws_argv(profile: str, args: Sequence[str]) -> List[str]:
    argv = ["aws", "--profile", profile, "--region", REGION, "--output", "json"]
    argv.extend(args)
    return argv


def _aws_json(
    runner: AwsRunner,
    env: Dict[str, str],
    profile: str,
    args: Sequence[str],
    what: str,
) -> dict:
    try:
        result = runner(_aws_argv(profile, args), dict(env))
    except CheckError:
        raise
    except Exception:
        raise CheckError(what + ": failed to execute AWS CLI")
    if result.returncode != 0:
        raise CheckError(what + ": AWS CLI exited with status " + str(result.returncode))
    try:
        payload = json.loads(result.stdout or "")
    except ValueError:
        raise CheckError(what + ": invalid JSON from AWS CLI")
    if not isinstance(payload, dict):
        raise CheckError(what + ": unexpected JSON shape from AWS CLI")
    return payload


def _aws_ok(runner: AwsRunner, env: Dict[str, str], profile: str, args: Sequence[str]) -> bool:
    try:
        result = runner(_aws_argv(profile, args), dict(env))
    except CheckError:
        raise
    except Exception:
        return False
    return result.returncode == 0


def _verify_account(
    runner: AwsRunner,
    env: Dict[str, str],
    profile: str,
    declared_account_id: str,
    emit: Reporter,
) -> None:
    payload = _aws_json(
        runner, env, profile, ["sts", "get-caller-identity"],
        profile + ": sts get-caller-identity",
    )
    if payload.get("Account") != declared_account_id:
        raise CheckError(
            profile + ": account mismatch: sts get-caller-identity returned a "
            "different account than declared"
        )
    emit("OK " + profile + ": identity verified, account matches declared ID")


def _preflight(
    runner: AwsRunner,
    env: Dict[str, str],
    profile: str,
    account_id: str,
    emit: Reporter,
    is_dev: bool,
) -> None:
    # Read-only preflight. LabInstanceProfile must exist in BOTH accounts.
    if not _aws_ok(runner, env, profile,
                   ["iam", "get-instance-profile", "--instance-profile-name", LAB_INSTANCE_PROFILE]):
        raise CheckError(profile + ": " + LAB_INSTANCE_PROFILE + " instance profile not found")
    emit("OK " + profile + ": " + LAB_INSTANCE_PROFILE + " exists")

    if is_dev:
        roles_payload = _aws_json(
            runner, env, profile, ["iam", "list-roles"], profile + ": iam list-roles"
        )
        roles = roles_payload.get("Roles", [])
        names = [r.get("RoleName", "") for r in roles if isinstance(r, dict)]
        if not any(LAB_EKS_CLUSTER_ROLE in name for name in names):
            raise CheckError(profile + ": no IAM role whose name contains " + LAB_EKS_CLUSTER_ROLE)
        if not any(LAB_EKS_NODE_ROLE in name for name in names):
            raise CheckError(profile + ": no IAM role whose name contains " + LAB_EKS_NODE_ROLE)
        emit("OK " + profile + ": IAM roles containing "
             + LAB_EKS_CLUSTER_ROLE + " and " + LAB_EKS_NODE_ROLE + " exist")
    else:
        vpcs_payload = _aws_json(
            runner, env, profile, ["ec2", "describe-vpcs"], profile + ": ec2 describe-vpcs"
        )
        vpcs = vpcs_payload.get("Vpcs", [])
        has_default = any(isinstance(v, dict) and v.get("IsDefault") is True for v in vpcs)
        if not has_default:
            raise CheckError(profile + ": no default VPC found")
        emit("OK " + profile + ": default VPC exists")

    # Informational only: tfstate bucket presence never fails the check.
    if is_dev:
        bucket = "sumak-dev-tfstate-" + account_id + "-" + REGION
    else:
        bucket = "sumak-dev-integration-tfstate-" + account_id + "-" + REGION
    exists = _aws_ok(runner, env, profile, ["s3api", "head-bucket", "--bucket", bucket])
    emit("INFO " + profile + ": tfstate bucket " + bucket + ": "
         + ("exists" if exists else "does not exist (informational)"))


def run_check(
    environment: str,
    credentials_path: os.PathLike,
    runner: AwsRunner = default_aws_runner,
    base_env: Optional[Dict[str, str]] = None,
    emit: Optional[Reporter] = None,
) -> int:
    if environment != "dev":
        raise CheckError("unknown environment: " + environment + " (only 'dev' is supported)")
    if emit is None:
        def emit(message: str) -> None:  # type: ignore[misc]
            print(message)

    credentials = load_credentials(credentials_path)
    secrets = credentials.secrets()
    source_env = dict(os.environ if base_env is None else base_env)

    raw_emit = emit

    def safe_emit(message: str) -> None:
        raw_emit(_redact(message, secrets))

    safe_emit(PROG + " check " + environment + ": region " + REGION)

    tmpdir = tempfile.mkdtemp(prefix="sumak-aws-")
    try:
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text())
        _write_private(shared_credentials_path, _aws_credentials_text(credentials))
        env = _aws_env(config_path, shared_credentials_path, source_env)

        try:
            # FIRST: verify BOTH accounts before any other call.
            _verify_account(runner, env, DEV_PROFILE, credentials.dev.account_id, safe_emit)
            _verify_account(runner, env, INTEGRATION_PROFILE,
                            credentials.integration.account_id, safe_emit)

            # Then read-only preflight.
            _preflight(runner, env, DEV_PROFILE, credentials.dev.account_id, safe_emit, is_dev=True)
            _preflight(runner, env, INTEGRATION_PROFILE, credentials.integration.account_id,
                       safe_emit, is_dev=False)
        except CheckError as exc:
            raise CheckError(_redact(str(exc), secrets))
    finally:
        shutil.rmtree(tmpdir, ignore_errors=True)

    safe_emit(PROG + " check " + environment + ": OK")
    return 0


def _repo_root() -> str:
    return os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def _default_credentials_path() -> str:
    override = os.environ.get("SUMAK_CREDENTIALS_FILE")
    if override:
        return override
    return os.path.join(_repo_root(), "credentials.env")


def _load_terraform_module():
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    import terraform  # noqa: WPS433
    return terraform


def _run_terraform(command: str, environment: str, credentials_path: str, options) -> int:
    """`sumak plan|apply dev`: run `check` first, then the ordered Terraform run."""
    tf = _load_terraform_module()
    tmpdir = None
    try:
        credentials = load_credentials(credentials_path)
        secrets = credentials.secrets()
        source_env = dict(os.environ)

        # Both commands run the existing check first and abort on failure.
        run_check(environment, credentials_path, base_env=source_env)

        tmpdir = tempfile.mkdtemp(prefix="sumak-tf-aws-")
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text())
        _write_private(shared_credentials_path, _aws_credentials_text(credentials))
        env = _aws_env(config_path, shared_credentials_path, source_env)

        def emit(message: str) -> None:
            print(_redact(message, secrets))

        return tf.run_terraform(
            command,
            environment,
            dev_account_id=credentials.dev.account_id,
            integration_account_id=credentials.integration.account_id,
            env=env,
            runner=default_aws_runner,
            emit=emit,
            repo_root=_repo_root(),
            secrets=secrets,
            allow_destroy=bool(getattr(options, "allow_destroy", False)),
            confirm=getattr(options, "confirm", None),
            interactive=sys.stdin.isatty(),
        )
    except (CredentialsError, CheckError, tf.TerraformError) as exc:
        print(PROG + ": error: " + _redact(str(exc), locals().get("secrets", [])), file=sys.stderr)
        return 1
    finally:
        if tmpdir:
            shutil.rmtree(tmpdir, ignore_errors=True)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        prog=PROG,
        description="SUMAK operator CLI. Slice 1 implements only 'check dev'; 'up' is not implemented.",
    )
    parser.add_argument(
        "--credentials",
        default=None,
        help="path to credentials.env (default: repo-root credentials.env or SUMAK_CREDENTIALS_FILE)",
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    check = subparsers.add_parser("check", help="read-only environment verification")
    check.add_argument("environment", help="environment to check (only 'dev')")

    up = subparsers.add_parser("up", help="NOT IMPLEMENTED in slice 1")
    up.add_argument("environment", nargs="?", default=None)

    plan = subparsers.add_parser(
        "plan", help="check first, then ordered read-only terraform plan (never applies; never writes state)")
    plan.add_argument("environment", help="environment to plan (only 'dev')")

    apply_p = subparsers.add_parser(
        "apply", help="check first, create state bucket if missing (BOTH accounts), ordered plan+apply")
    apply_p.add_argument("environment", help="environment to apply (only 'dev')")
    apply_p.add_argument("--confirm", default=None, metavar="ACCOUNT_ID",
                         help="non-interactive confirmation; must equal the declared dev account id")
    apply_p.add_argument("--allow-destroy", action="store_true",
                         help="allow plans that destroy or replace resources (refused by default)")

    args = parser.parse_args(argv)

    if args.command == "up":
        print(PROG + ": " + UP_NOT_IMPLEMENTED, file=sys.stderr)
        return 1

    credentials_path = args.credentials or _default_credentials_path()

    if args.command in ("plan", "apply"):
        return _run_terraform(args.command, args.environment, credentials_path, args)
    try:
        return run_check(args.environment, credentials_path)
    except (CredentialsError, CheckError) as exc:
        print(PROG + ": error: " + str(exc), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
