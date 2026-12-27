#!/usr/bin/env python3
"""SUMAK operator CLI (SCRUM-178 slice 1; per-environment since SCRUM-182).

`check|plan|apply|images <dev|qa|prod>`; `up` is not implemented. Environments live in environments.py.
It parses credentials.env as plain KEY=VALUE (never sourced/evaluated; unknown or duplicate keys
are rejected). Each environment reads ONLY its own keys (SUMAK_DEV_*, SUMAK_QA_*, SUMAK_PROD_*);
another environment's keys are ignored and never required, so a file holding only SUMAK_QA_* works
for `check qa`. It materializes a temporary AWS config/credentials pair (mode 0600; profile
`sumak-dev` + `sumak-dev-integration` for dev, `sumak-qa` for qa, `sumak-prod-core` for prod; region
us-east-1), verifies the AWS account(s) with `sts get-caller-identity` against the declared account
IDs first (dev has an integration account, qa/prod do not), then runs read-only preflight checks.
Only read-only AWS calls are made. No secret is ever printed, logged, or passed in command
arguments.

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

def _load_environments():
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    import environments  # noqa: WPS433
    return environments


envs = _load_environments()
Environment = envs.Environment

DEV_PROFILE = envs.ENVIRONMENTS["dev"].aws_profile
INTEGRATION_PROFILE = "sumak-dev-integration"
PROFILES = (DEV_PROFILE, INTEGRATION_PROFILE)  # dev profiles; see profiles_for()

PREFIX_DEV = envs.ENVIRONMENTS["dev"].key_prefix
PREFIX_INTEGRATION = "SUMAK_DEV_INTEGRATION"

KEY_ACCOUNT_ID = "AWS_ACCOUNT_ID"
KEY_ACCESS_KEY_ID = "AWS_ACCESS_KEY_ID"
KEY_SECRET_ACCESS_KEY = "AWS_SECRET_ACCESS_KEY"
KEY_SESSION_TOKEN = "AWS_SESSION_TOKEN"

TELEGRAM_BOT_TOKEN_KEY = envs.ENVIRONMENTS["dev"].telegram_bot_token_key
TELEGRAM_CHAT_ID_KEY = envs.ENVIRONMENTS["dev"].telegram_chat_id_key

LAB_INSTANCE_PROFILE = "LabInstanceProfile"
LAB_EKS_CLUSTER_ROLE = "LabEksClusterRole"
LAB_EKS_NODE_ROLE = "LabEksNodeRole"

KEY_NAME_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*\Z")

UP_NOT_IMPLEMENTED = (
    "'up' is not implemented yet; provides '" + PROG
    + " check|plan|apply <dev|qa|prod>' (up is NOT_RUN)"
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
    account: AccountCredentials  # the environment's own account
    integration: Optional[AccountCredentials]  # dev only
    telegram_bot_token: str
    telegram_chat_id: str

    @property
    def dev(self) -> AccountCredentials:  # backward-compatible alias
        return self.account

    def secrets(self) -> List[str]:
        values: List[str] = []
        for account in (self.account, self.integration):
            if account is None:
                continue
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


def get_environment(name: str) -> "Environment":
    try:
        return envs.get_environment(name)
    except ValueError as exc:
        raise CheckError(str(exc))


def account_prefixes(env: "Environment") -> List[str]:
    prefixes = [env.key_prefix]
    if env.needs_integration_account:
        prefixes.append(env.key_prefix + "_INTEGRATION")
    return prefixes


def _env_keys(env: "Environment") -> List[str]:
    """Keys of ONE environment: required account keys (+ Telegram keys)."""
    keys: List[str] = []
    for prefix in account_prefixes(env):
        for suffix in (KEY_ACCOUNT_ID, KEY_ACCESS_KEY_ID, KEY_SECRET_ACCESS_KEY, KEY_SESSION_TOKEN):
            keys.append(prefix + "_" + suffix)
    return keys


def required_keys(env: "Environment") -> List[str]:
    keys = _env_keys(env)
    if env.name == "dev":  # dev Telegram values stay mandatory (unchanged behaviour)
        keys.extend([env.telegram_bot_token_key, env.telegram_chat_id_key])
    return keys


def optional_keys(env: "Environment") -> List[str]:
    return [] if env.name == "dev" else [env.telegram_bot_token_key, env.telegram_chat_id_key]


def profiles_for(env: "Environment") -> List[str]:
    return [env.aws_profile] + ([INTEGRATION_PROFILE] if env.needs_integration_account else [])


REQUIRED_KEYS = tuple(required_keys(envs.ENVIRONMENTS["dev"]))
REQUIRED_KEY_SET = frozenset(REQUIRED_KEYS)
# every key of every environment is KNOWN; only the selected environment's keys are READ
ALL_KNOWN_KEYS = frozenset(
    key for e in envs.ENVIRONMENTS.values()
    for key in required_keys(e) + optional_keys(e))


def parse_credentials_text(text: str, source: str, environment: str = "dev") -> Dict[str, str]:
    """Parse plain KEY=VALUE lines. Never source/eval. Reject unknown or duplicate keys, and
    missing keys of the selected environment. Keys of other environments are ignored (never
    required, never read). Values are verbatim; no quote stripping."""
    env = get_environment(environment)
    own_required = frozenset(required_keys(env))
    own_keys = own_required | frozenset(optional_keys(env))
    if "\x00" in text:
        raise CredentialsError(source + ": NUL byte is not allowed")
    entries: Dict[str, str] = {}
    seen: set = set()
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
        if key not in ALL_KNOWN_KEYS:
            # Do not echo the key name: it may itself contain secret material.
            raise CredentialsError(source + ": line " + str(lineno) + ": unknown key")
        if key in seen:
            raise CredentialsError(source + ": duplicate key: " + key)
        seen.add(key)
        if key in own_keys:
            entries[key] = value
    missing = sorted(own_required - set(entries))
    if missing:
        raise CredentialsError(
            source + ": missing key(s) for environment '" + env.name + "': " + ", ".join(missing))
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


def load_credentials(path: os.PathLike, environment: str = "dev") -> Credentials:
    path_str = os.fspath(path)
    try:
        if path_str == "/dev/stdin":
            # Docker owns the pipe; reuse the open descriptor as the unprivileged CLI user.
            text = sys.stdin.read()
        else:
            with open(path_str, "r", encoding="utf-8") as handle:
                text = handle.read()
    except OSError as exc:
        raise CredentialsError(
            "cannot read credentials file " + path_str + ": " + (exc.strerror or "I/O error")
        )
    env = get_environment(environment)
    entries = parse_credentials_text(text, path_str, environment)
    account = _account(entries, env.key_prefix)
    integration: Optional[AccountCredentials] = None
    if env.needs_integration_account:
        integration_prefix = env.key_prefix + "_INTEGRATION"
        integration = _account(entries, integration_prefix)
        if account.account_id == integration.account_id:
            raise CredentialsError(
                "the two account IDs must differ: "
                + env.key_prefix + "_" + KEY_ACCOUNT_ID + " vs "
                + integration_prefix + "_" + KEY_ACCOUNT_ID
            )
    bot_key, chat_key = env.telegram_bot_token_key, env.telegram_chat_id_key
    telegram_bot_token = entries.get(bot_key, "")
    telegram_chat_id = entries.get(chat_key, "")
    telegram_required = env.name == "dev"
    if telegram_required or bot_key in entries or chat_key in entries:
        if telegram_bot_token == "":
            raise CredentialsError(bot_key + " must not be empty (Telegram values required)")
        if telegram_chat_id == "":
            raise CredentialsError(chat_key + " must not be empty (Telegram values required)")
    return Credentials(account, integration, telegram_bot_token, telegram_chat_id)


def _write_private(path: str, content: str) -> None:
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        handle.write(content)
    os.chmod(path, 0o600)


def _aws_config_text(environment: str = "dev") -> str:
    lines: List[str] = []
    for profile in profiles_for(get_environment(environment)):
        lines.append("[profile " + profile + "]")
        lines.append("region = " + REGION)
        lines.append("output = json")
        lines.append("")
    return "\n".join(lines)


def _aws_credentials_text(credentials: Credentials, environment: str = "dev") -> str:
    env = get_environment(environment)
    sections = [(env.aws_profile, credentials.account)]
    if env.needs_integration_account and credentials.integration is not None:
        sections.append((INTEGRATION_PROFILE, credentials.integration))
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


def _check_instance_profile(runner: AwsRunner, env: Dict[str, str], profile: str) -> None:
    args = ["iam", "get-instance-profile", "--instance-profile-name", LAB_INSTANCE_PROFILE]
    if profile != "sumak-qa":
        if not _aws_ok(runner, env, profile, args):
            raise CheckError(profile + ": " + LAB_INSTANCE_PROFILE + " instance profile not found")
        return
    failure = profile + ": unable to verify " + LAB_INSTANCE_PROFILE + " via iam:GetInstanceProfile"
    try:
        result = runner(_aws_argv(profile, args), dict(env))
    except Exception:
        raise CheckError(failure) from None
    if result.returncode != 0:
        # AWS error text can contain principal details. Report only known error codes.
        if "(NoSuchEntity)" in result.stderr:
            raise CheckError(profile + ": " + LAB_INSTANCE_PROFILE + " instance profile not found")
        for code in ("AccessDenied", "AccessDeniedException", "ExpiredToken", "InvalidClientTokenId"):
            if "(" + code + ")" in result.stderr:
                raise CheckError(failure + ": " + code)
        raise CheckError(failure)


def _preflight(
    runner: AwsRunner,
    env: Dict[str, str],
    profile: str,
    account_id: str,
    emit: Reporter,
    is_dev: bool,
    bucket_prefix: str = "sumak-dev",
) -> None:
    _check_instance_profile(runner, env, profile)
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
        bucket = bucket_prefix + "-tfstate-" + account_id + "-" + REGION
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
    env_def = get_environment(environment)
    if emit is None:
        def emit(message: str) -> None:  # type: ignore[misc]
            print(message)

    credentials = load_credentials(credentials_path, environment)
    secrets = credentials.secrets()
    source_env = dict(os.environ if base_env is None else base_env)

    raw_emit = emit

    def safe_emit(message: str) -> None:
        raw_emit(_redact(message, secrets))

    safe_emit(PROG + " check " + environment + ": region " + REGION)

    tmpdir = _profile_dir(environment, "sumak-aws-")
    try:
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text(environment))
        _write_private(shared_credentials_path, _aws_credentials_text(credentials, environment))
        env = _aws_env(config_path, shared_credentials_path, source_env)

        try:
            # FIRST: verify EVERY account of the environment before any other call.
            _verify_account(runner, env, env_def.aws_profile, credentials.account.account_id, safe_emit)
            if credentials.integration is not None:
                _verify_account(runner, env, INTEGRATION_PROFILE,
                                credentials.integration.account_id, safe_emit)

            # Then read-only preflight.
            _preflight(runner, env, env_def.aws_profile, credentials.account.account_id, safe_emit,
                       is_dev=True, bucket_prefix=env_def.state_bucket_prefix)
            if credentials.integration is not None:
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


def _profile_dir(environment: str, prefix: str) -> str:
    if environment != "prod":
        return tempfile.mkdtemp(prefix=prefix)
    access = _load_module("access")
    try:
        return tempfile.mkdtemp(prefix=prefix, dir=access.production_tmpfs())
    except (access.AccessError, OSError):
        raise CheckError("Cannot create private PROD profile on verified tmpfs") from None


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


IMAGES_RUNNER = None  # replaced by tests; None = the real docker/trivy runner of images.py


def _secret_runner(argv: List[str], env: Dict[str, str], stdin: Optional[str] = None):
    """AWS CLI runner that can feed a secret through stdin (never argv)."""
    return _load_module("access").default_runner(argv, env, stdin)


def _n8n_root_hook(env_def, account_id: str, env: Dict[str, str], credentials: Credentials, credentials_path: str,
                   build_images: bool, emit: Reporter):
    """Runs right before the n8n root: SSM parameters first, then the three images in this account's ECR."""
    tf, n8n = _load_terraform_module(), _load_module("n8n")

    def hook(root: str) -> None:
        if root != "n8n" or env_def.name not in n8n.ENVIRONMENTS:
            return
        try:
            n8n.ensure_parameters(env_def, env, credentials.telegram_bot_token, credentials.telegram_chat_id,
                                  runner=_secret_runner, emit=emit)
            if n8n.images_present(env_def, env, n8n.load_digests(_repo_root(), env_def.name), runner=_secret_runner):
                return
        except n8n.N8nError as exc:
            raise tf.TerraformError(str(exc))
        command = PROG + " images " + env_def.name + " --only " + n8n.IMAGES_ARGUMENT
        if not build_images:
            raise tf.TerraformError("the n8n images are not in the " + env_def.name + " ECR; run: ./" + command
                                    + "  then: ./" + PROG + " apply " + env_def.name)
        opts = argparse.Namespace(only=n8n.IMAGES_ARGUMENT, dry_run=False, skip_scan=False, allow_vulnerable=False,
                                  allow_dirty=False)
        if _run_images(env_def.name, credentials_path, opts, runner=IMAGES_RUNNER):
            raise tf.TerraformError("building or pushing the n8n images failed (see above); fix it and rerun ./" + PROG
                                    + " up " + env_def.name)

    return hook


def _n8n_preflight(env_def, env: Dict[str, str], credentials: Credentials) -> None:
    """Read-only: fail before any apply when n8n cannot work (no Telegram values)."""
    n8n = _load_module("n8n")
    if env_def.name not in n8n.ENVIRONMENTS:
        return
    try:
        n8n.preflight(env_def, env, credentials.telegram_bot_token, credentials.telegram_chat_id, runner=_secret_runner)
    except n8n.N8nError as exc:
        raise CheckError(str(exc))


def _run_terraform(command: str, environment: str, credentials_path: str, options) -> int:
    """`sumak plan|apply <env>`: run `check` first, then the ordered Terraform run."""
    tf = _load_terraform_module()
    tmpdir = None
    try:
        get_environment(environment)
        credentials = load_credentials(credentials_path, environment)
        secrets = credentials.secrets()
        source_env = dict(os.environ)

        # Both commands run the existing check first and abort on failure.
        run_check(environment, credentials_path, base_env=source_env)

        tmpdir = _profile_dir(environment, "sumak-tf-aws-")
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text(environment))
        _write_private(shared_credentials_path, _aws_credentials_text(credentials, environment))
        env = _aws_env(config_path, shared_credentials_path, source_env)

        def emit(message: str) -> None:
            print(_redact(message, secrets))

        hooks = {}
        if command == "apply":
            env_def = get_environment(environment)
            _n8n_preflight(env_def, env, credentials)
            hooks["before_root"] = _n8n_root_hook(env_def, credentials.account.account_id, env, credentials,
                                                  credentials_path, bool(getattr(options, "build_images", False)), emit)

        return tf.run_terraform(
            command,
            environment,
            account_id=credentials.account.account_id,
            integration_account_id=credentials.integration.account_id if credentials.integration else "",
            env=env,
            runner=default_aws_runner,
            emit=emit,
            repo_root=_repo_root(),
            secrets=secrets,
            allow_destroy=bool(getattr(options, "allow_destroy", False)),
            confirm=getattr(options, "confirm", None),
            interactive=sys.stdin.isatty(),
            **hooks,
        )
    except (CredentialsError, CheckError, tf.TerraformError) as exc:
        print(PROG + ": error: " + _redact(str(exc), locals().get("secrets", [])), file=sys.stderr)
        return 1
    finally:
        if tmpdir:
            shutil.rmtree(tmpdir, ignore_errors=True)


def _load_images_module():
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    import images  # noqa: WPS433
    return images


def _run_images(environment: str, credentials_path: str, options, runner=None) -> int:
    """`sumak images <env>`: verify the account, then build, scan and push every image by digest."""
    im = _load_images_module()
    tmpdir = None
    secrets: List[str] = []
    try:
        env_def = get_environment(environment)
        if options.dry_run:  # no docker/aws calls; credentials are read only for the account id
            try:
                account_id = load_credentials(credentials_path, environment).account.account_id
            except CredentialsError:
                account_id = "<account-id>"
            return im.run_images(environment, account_id, env_def.aws_profile, {}, _repo_root(), only=options.only,
                                 dry_run=True, skip_scan=options.skip_scan)
        credentials = load_credentials(credentials_path, environment)
        secrets = credentials.secrets()
        source_env = dict(os.environ)
        tmpdir = _profile_dir(environment, "sumak-img-aws-")
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text(environment))
        _write_private(shared_credentials_path, _aws_credentials_text(credentials, environment))
        env = _aws_env(config_path, shared_credentials_path, source_env)
        _verify_account(default_aws_runner, env, env_def.aws_profile, credentials.account.account_id,
                        lambda m: print(_redact(m, secrets)))
        kwargs = {} if runner is None else {"runner": runner}
        return im.run_images(
            environment, credentials.account.account_id, env_def.aws_profile, env, _repo_root(),
            only=options.only, skip_scan=options.skip_scan, allow_vulnerable=options.allow_vulnerable,
            allow_dirty=options.allow_dirty, tree_dirty=os.environ.get("SUMAK_TREE_DIRTY") == "1",
            emit=print, secrets=secrets, **kwargs)
    except (CredentialsError, CheckError, im.ImagesError) as exc:
        print(PROG + ": error: " + _redact(str(exc), secrets), file=sys.stderr)
        return 1
    finally:
        if tmpdir:
            shutil.rmtree(tmpdir, ignore_errors=True)


def _load_module(name: str):
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    return __import__(name)


def _run_private(kind: str, environment: str, credentials_path: str, options, runner=None) -> int:
    """`sumak access <env> eks|rds` and `sumak db-bootstrap <env>` (SCRUM-289): verify the account, then use the SSM tunnel."""
    acc = _load_module("access")
    dbb = _load_module("db_bootstrap")
    dep = _load_module("deploy")
    tmpdir = None
    secrets: List[str] = []
    try:
        env_def = get_environment(environment)
        if kind == "deploy" and options.dry_run:  # plan only: no AWS or cluster call; credentials only for the account id
            try:
                account_id = load_credentials(credentials_path, environment).account.account_id
            except CredentialsError:
                account_id = "<account-id>"
            return dep.run_deploy(env_def, account_id, {}, _repo_root(), only=options.only, dry_run=True,
                                  skip_wait=options.skip_wait, emit=print)
        credentials = load_credentials(credentials_path, environment)
        secrets = credentials.secrets()
        tmpdir = _profile_dir(environment, "sumak-acc-aws-")
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text(environment))
        _write_private(shared_credentials_path, _aws_credentials_text(credentials, environment))
        env = _aws_env(config_path, shared_credentials_path, dict(os.environ))
        _verify_account(default_aws_runner, env, env_def.aws_profile, credentials.account.account_id,
                        lambda m: print(_redact(m, secrets)))
        kwargs = {} if runner is None else {"runner": runner}
        if kind == "access":
            return acc.run_access(env_def, options.target, _repo_root(), env, emit=print, **kwargs)
        if kind == "deploy":
            return dep.run_deploy(env_def, credentials.account.account_id, env, _repo_root(), only=options.only,
                                  skip_wait=options.skip_wait, emit=print, **kwargs)
        return dbb.run_db_bootstrap(env_def, env, _repo_root(), rotate=options.rotate, emit=print, **kwargs)
    except (CredentialsError, CheckError, acc.AccessError, dbb.BootstrapError, dep.DeployError) as exc:
        print(PROG + ": error: " + _redact(str(exc), secrets), file=sys.stderr)
        return 1
    finally:
        if tmpdir:
            shutil.rmtree(tmpdir, ignore_errors=True)


def _git_commit() -> str:
    env_commit = os.environ.get("SUMAK_GIT_COMMIT", "").strip()
    if env_commit:
        return env_commit
    try:
        return subprocess.run(["git", "-C", _repo_root(), "rev-parse", "HEAD"], capture_output=True, text=True,
                              timeout=10).stdout.strip() or "unknown"
    except (OSError, subprocess.SubprocessError):
        return "unknown"


def _confirm_infra(environment: str, account_id: str, assume_yes: bool, isatty: Callable[[], bool],
                   ask: Callable[[str], str] = input) -> bool:
    """The ONE confirmation before any plan+apply. --yes skips it; without a TTY and without --yes nothing is applied."""
    if assume_yes:
        return True
    if not isatty():
        raise CheckError("infra needs an operator confirmation but stdin is not a terminal: rerun with --yes to apply "
                         "the Terraform roots without a prompt")
    answer = ask("Plan and apply every Terraform root of " + environment + " (account " + account_id + "), one by one? "
                 "Destroy/replace is refused. Type the environment name to continue: ")
    return answer.strip() == environment


def _run_up(environment: str, credentials_path: str, options, phase_overrides=None, confirm=None) -> int:
    """`sumak up <env>`: sequence the phases; each one reuses the existing command implementation."""
    import io
    from contextlib import redirect_stderr
    up = _load_module("up")
    acc = _load_module("access")
    secrets: List[str] = []
    try:
        env_def = get_environment(environment)
        if environment not in up.SUPPORTED_ENVIRONMENTS:
            raise CheckError("up supports only qa or prod")
        try:
            credentials = load_credentials(credentials_path, environment)
            secrets = credentials.secrets()
        except CredentialsError:
            if not options.dry_run:
                raise
            credentials = None
        account_id = credentials.account.account_id if credentials else "<account-id>"
        # Bind the log handlers to the real stderr before any phase captures it.
        acc.setup_logging()
        _load_images_module()._setup_logging()

        def guard(fn):
            """Run an existing command wrapper that prints its own errors; turn rc!=0 into an exception with its text."""
            def run():
                buf = io.StringIO()
                with redirect_stderr(buf):
                    rc = fn()
                text = buf.getvalue()
                if text:
                    print(text, file=sys.stderr, end="")
                if rc:
                    raise up.PhaseFailed(text.strip() or "exit status " + str(rc))
                return 0
            return run

        def session(body):
            tmpdir = _profile_dir(environment, "sumak-up-aws-")
            try:
                os.chmod(tmpdir, 0o700)
                config_path = os.path.join(tmpdir, "config")
                shared = os.path.join(tmpdir, "credentials")
                _write_private(config_path, _aws_config_text(environment))
                _write_private(shared, _aws_credentials_text(credentials, environment))
                env = _aws_env(config_path, shared, dict(os.environ))
                _verify_account(default_aws_runner, env, env_def.aws_profile, account_id, lambda m: print(_redact(m, secrets)))
                return body(env)
            finally:
                shutil.rmtree(tmpdir, ignore_errors=True)

        def infra():
            # No up-front plan of all roots: on a first run there is no state bucket and dependent roots need their
            # upstream applied. apply plans, shows and applies root by root.
            tf = _load_terraform_module()
            try:
                tf.check_tfvars_overrides(_repo_root(), env_def, dict(os.environ))
            except tf.TerraformError as exc:
                raise up.PhaseFailed(str(exc))
            if os.environ.get("SUMAK_TREE_DIRTY") == "1":  # images (n8n included) need a clean checkout
                raise up.PhaseFailed("working tree has uncommitted tracked changes; commit or stash them (nothing was applied)")
            if not (confirm or _confirm_infra)(environment, account_id, options.yes, sys.stdin.isatty):
                raise up.PhaseFailed("infra not confirmed; nothing was applied")
            # destroy/replace is never allowed from `up`
            guard(lambda: _run_terraform("apply", environment, credentials_path,
                                         argparse.Namespace(confirm=account_id, allow_destroy=False,
                                                            build_images=True)))()

        img_opts = argparse.Namespace(only=None, dry_run=False, skip_scan=False, allow_vulnerable=False, allow_dirty=False)
        def check():
            run_check(environment, credentials_path)
            session(lambda env: _n8n_preflight(env_def, env, credentials))
            return 0

        def notify():
            sender = _load_module("notify")
            up.register_notify_hook(lambda _name, _summary: session(
                lambda env: sender.send(env_def, env, probe=sender.https_probe)))
            try:
                return up.notify_phase(environment, {"environment": environment})
            finally:
                up.register_notify_hook(None)

        phases = {
            "check": guard(check),
            "infra": infra,
            "images": guard(lambda: _run_images(environment, credentials_path, img_opts)),
            "database": guard(lambda: _run_private("db", environment, credentials_path,
                                                   argparse.Namespace(rotate=False))),
            "deploy": guard(lambda: _run_private("deploy", environment, credentials_path,
                                                 argparse.Namespace(only=None, dry_run=False, skip_wait=False))),
            "admin": lambda: session(lambda env: up.run_admin(env_def, env, _repo_root(),
                                                              rotate=bool(options.rotate_admin), emit=print)),
            "smoke": lambda: session(lambda env: up.run_smoke(env_def, env, emit=print)),
            "verify": lambda: session(lambda env: _load_module("verify").run_verify_phase(
                env_def, env, _repo_root(), emit=print)),
            "notify": notify,
        }
        phases.update(phase_overrides or {})
        return up.run_up(environment, phases, _repo_root(), from_phase=options.from_phase, only=options.only,
                         dry_run=options.dry_run, commit=_git_commit(), redact=lambda m: _redact(m, secrets))
    except (CredentialsError, CheckError, up.UpError) as exc:
        print(PROG + ": error: " + _redact(str(exc), secrets), file=sys.stderr)
        return 1


def _run_down(environment: str, credentials_path: str, options, runner=None, tf_destroy=None, **tunnel_kwargs) -> int:
    """`sumak down <env> --confirm <account id>` (SCRUM-293): refuse before any AWS call unless --confirm matches."""
    dn = _load_module("down")
    tf = _load_terraform_module()
    tmpdir = None
    secrets: List[str] = []
    try:
        env_def = get_environment(environment)
        if environment not in dn.SUPPORTED_ENVIRONMENTS:
            raise CheckError("down supports only qa or prod")
        if options.confirm is None and not options.dry_run:
            raise CheckError("refusing to tear down " + environment + " without --confirm <account id>; nothing was changed")
        credentials = load_credentials(credentials_path, environment)
        secrets = credentials.secrets()
        account_id = credentials.account.account_id
        if options.confirm is not None and options.confirm != account_id:
            raise CheckError("--confirm does not match the account id of " + environment + "; nothing was changed")
        tmpdir = _profile_dir(environment, "sumak-down-aws-")
        os.chmod(tmpdir, 0o700)
        config_path = os.path.join(tmpdir, "config")
        shared_credentials_path = os.path.join(tmpdir, "credentials")
        _write_private(config_path, _aws_config_text(environment))
        _write_private(shared_credentials_path, _aws_credentials_text(credentials, environment))
        env = _aws_env(config_path, shared_credentials_path, dict(os.environ))
        _verify_account(default_aws_runner, env, env_def.aws_profile, account_id, lambda m: print(_redact(m, secrets)))
        if tf_destroy is None:
            ctx = tf.build_ctx(environment, account_id, env, runner=default_aws_runner,
                               emit=lambda m: print(_redact(m, secrets)), repo_root=_repo_root(), secrets=secrets)
            tf_destroy = lambda root: tf.run_destroy_root(ctx, root)  # noqa: E731
        kwargs = {} if runner is None else {"runner": runner}
        return dn.run_down(env_def, account_id, options.confirm, env, _repo_root(), dry_run=options.dry_run, tf_destroy=tf_destroy,
                           emit=lambda m: print(_redact(m, secrets)), redact=lambda m: _redact(m, secrets), **kwargs, **tunnel_kwargs)
    except (CredentialsError, CheckError, dn.DownError, tf.TerraformError) as exc:
        print(PROG + ": error: " + _redact(str(exc), secrets), file=sys.stderr)
        return 1
    finally:
        if tmpdir:
            shutil.rmtree(tmpdir, ignore_errors=True)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        prog=PROG,
        description="SUMAK operator CLI: check|plan|apply <dev|qa|prod>; 'up' is not implemented. "
        "Each environment reads only its own SUMAK_<ENV>_* credential keys.",
    )
    parser.add_argument(
        "--credentials",
        default=None,
        help="path to credentials.env (default: repo-root credentials.env or SUMAK_CREDENTIALS_FILE)",
    )
    subparsers = parser.add_subparsers(dest="command", required=True)

    check = subparsers.add_parser("check", help="read-only environment verification")
    check.add_argument("environment", help="environment to check: dev, qa or prod")

    up = subparsers.add_parser(
        "up", help="bring a whole environment up: check, infra, images, database, deploy, admin, smoke, verify, notify")
    up.add_argument("environment", help="environment: qa or prod")
    up.add_argument("--yes", action="store_true", help="skip the single infra confirmation (required without a TTY)")
    up.add_argument("--from", dest="from_phase", default=None, metavar="PHASE", help="redo this phase and every later one")
    up.add_argument("--only", default=None, metavar="PHASE", help="run just this phase")
    up.add_argument("--dry-run", action="store_true", help="print the phase plan; execute nothing")
    up.add_argument("--rotate-admin", action="store_true", help="DANGEROUS: new admin password (admin phase)")

    down = subparsers.add_parser(
        "down", help="tear an environment down (qa|prod): empty ECR/S3, lift deletion protection, destroy roots in reverse order")
    down.add_argument("environment", help="environment: qa or prod")
    down.add_argument("--confirm", default=None, metavar="ACCOUNT_ID",
                      help="REQUIRED to change anything; must equal the live and declared account id of the environment")
    down.add_argument("--dry-run", action="store_true", help="only list what would be removed (read-only)")

    plan = subparsers.add_parser(
        "plan", help="check first, then ordered read-only terraform plan (never applies; never writes state)")
    plan.add_argument("environment", help="environment to plan: dev, qa or prod")

    apply_p = subparsers.add_parser(
        "apply", help="check first, create state bucket if missing (BOTH accounts), ordered plan+apply")
    apply_p.add_argument("environment", help="environment to apply: dev, qa or prod")
    apply_p.add_argument("--confirm", default=None, metavar="ACCOUNT_ID",
                         help="non-interactive confirmation; must equal the declared account id of THE selected environment")
    apply_p.add_argument("--allow-destroy", action="store_true",
                         help="allow plans that destroy or replace resources (refused by default)")

    img = subparsers.add_parser(
        "images", help="build, scan and push every deployable image by digest to the environment ECR")
    img.add_argument("environment", help="environment: dev, qa or prod")
    img.add_argument("--only", default=None, metavar="NAME[,NAME]", help="only these images")
    img.add_argument("--dry-run", action="store_true", help="print the plan; no docker or aws calls")
    img.add_argument("--skip-scan", action="store_true",
                     help="DANGEROUS: do not scan images with trivy (off by default; warns loudly)")
    img.add_argument("--allow-vulnerable", action="store_true",
                     help="DANGEROUS: push even with HIGH/CRITICAL findings (off by default; logged as WARN)")
    img.add_argument("--allow-dirty", action="store_true",
                     help="build from a tree with uncommitted tracked changes (refused by default)")

    acc_p = subparsers.add_parser(
        "access", help="open an SSM tunnel to the private EKS API or RDS on a free local port until Ctrl+C")
    acc_p.add_argument("environment", help="environment: dev, qa or prod")
    acc_p.add_argument("target", choices=("eks", "rds"))

    dbb_p = subparsers.add_parser(
        "db-bootstrap", help="idempotently create databases and least-privilege roles for the four services (qa|prod)")
    dbb_p.add_argument("environment", help="environment: qa or prod")
    dbb_p.add_argument("--rotate", action="store_true",
                       help="DANGEROUS: also rotate the password of roles that already exist (off by default)")

    dep_p = subparsers.add_parser(
        "deploy", help="roll out platform, services and edge from .sumak/digests-<env>.json through the SSM tunnel")
    dep_p.add_argument("environment", help="environment: qa or prod (prod needs config/prod and infra/k8s/prod)")
    dep_p.add_argument("--only", default=None, metavar="NAME[,NAME]", help="only these components")
    dep_p.add_argument("--dry-run", action="store_true", help="print the plan; no AWS or cluster call")
    dep_p.add_argument("--skip-wait", action="store_true", help="do not wait for helm/rollout readiness (jobs are still awaited)")

    args = parser.parse_args(argv)

    credentials_path = args.credentials or _default_credentials_path()

    if args.command == "up":
        return _run_up(args.environment, credentials_path, args)
    if args.command == "down":
        return _run_down(args.environment, credentials_path, args)

    if args.command in ("access", "db-bootstrap", "deploy"):
        return _run_private({"access": "access", "db-bootstrap": "db", "deploy": "deploy"}[args.command], args.environment, credentials_path, args)
    if args.command == "images":
        return _run_images(args.environment, credentials_path, args)
    if args.command in ("plan", "apply"):
        return _run_terraform(args.command, args.environment, credentials_path, args)
    try:
        return run_check(args.environment, credentials_path)
    except (CredentialsError, CheckError) as exc:
        print(PROG + ": error: " + str(exc), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
