"""n8n prerequisites of `up`/`apply` (SCRUM-300): SSM parameters and images before the n8n Terraform root; stdlib only.

The host reads SecureStrings under /sumak/<env>/n8n/ at first boot. Six are generated here (never rotated);
the Telegram bot token and test chat ID come from credentials.env (SUMAK_<ENV>_TELEGRAM_*), unless already stored.
Values travel only through stdin and captured output: never argv, logs or disk.
"""
from __future__ import annotations

import json
import logging
import os
import re
import secrets
from typing import Callable, Dict, Optional

import access
from access import _log

ENVIRONMENTS = ("qa", "prod")
IMAGE_NAMES = ("n8n", "n8n-postgres", "n8n-nginx")
IMAGES_ARGUMENT = ",".join(IMAGE_NAMES)
DIGEST_RE = re.compile(r"^sha256:[0-9a-f]{64}$")
UNSET = "__UNSET__"
GENERATED: Dict[str, Callable[[], str]] = {
    "postgres-password": lambda: secrets.token_urlsafe(32),
    "encryption-key": lambda: secrets.token_urlsafe(48),
    "webhook-credential": lambda: secrets.token_hex(32),
    "webhook-hmac-key": lambda: secrets.token_hex(32),
    # "Connect with Telegram": the n8n host signs, notification-svc verifies (different values).
    "telegram-link-credential": lambda: secrets.token_hex(32),
    "telegram-link-hmac-key": lambda: secrets.token_hex(32),
}


class N8nError(Exception):
    """A prerequisite of the n8n host is missing; the message says how to provide it."""


def parameter_name(environment: str, key: str) -> str:
    return "/sumak/" + environment + "/n8n/" + key


def _aws(environment, env, args, runner, stdin: Optional[str] = None):
    argv = ["aws", "--profile", environment.aws_profile, "--region", access.REGION, *args]
    try:
        return runner(argv, dict(env), stdin)
    except Exception:
        raise N8nError("failed to execute the AWS CLI (" + " ".join(args[:2]) + ")")


def read_parameter(environment, env, key: str, runner=access.default_runner) -> Optional[str]:
    """Stored value, or None when the parameter is absent or still the placeholder."""
    res = _aws(environment, env, ["ssm", "get-parameter", "--name", parameter_name(environment.name, key),
                                  "--with-decryption", "--query", "Parameter.Value", "--output", "text"], runner)
    if res.returncode != 0:
        if "ParameterNotFound" in (res.stderr or ""):
            return None
        raise N8nError("cannot read " + parameter_name(environment.name, key) + " (AWS CLI status "
                       + str(res.returncode) + ")")
    value = (res.stdout or "").rstrip("\n")
    return None if value in ("", UNSET) else value


def _put(environment, env, key: str, value: str, overwrite: bool, runner) -> None:
    name = parameter_name(environment.name, key)
    request = {"Name": name, "Value": value, "Type": "SecureString", "Overwrite": overwrite}
    res = _aws(environment, env, ["ssm", "put-parameter", "--cli-input-json", "file:///dev/stdin"], runner,
               json.dumps(request))
    if res.returncode != 0:
        _log(logging.ERROR, "n8n_parameters", "cannot store parameter", parameter=name, error_code="ssm_put_failed")
        raise N8nError("cannot store " + name + " (AWS CLI status " + str(res.returncode) + ")")
    _log(logging.INFO, "n8n_parameters", "parameter stored", parameter=name)


def _telegram(environment, env, token: str, chat_id: str, runner) -> Dict[str, str]:
    """Telegram values to write (only new or changed ones); raises when neither source has them."""
    if chat_id and not re.match(r"^-?[0-9]+$", chat_id):
        raise N8nError(environment.telegram_chat_id_key + " must be a numeric Telegram chat ID")
    writes: Dict[str, str] = {}
    missing = []
    for key, wanted, variable in (("telegram-bot-token", token, environment.telegram_bot_token_key),
                                  ("telegram-test-chat-id", chat_id, environment.telegram_chat_id_key)):
        stored = read_parameter(environment, env, key, runner)
        if wanted and wanted != stored:
            writes[key] = wanted
        elif not wanted and stored is None:
            missing.append(variable)
    if missing:
        _log(logging.ERROR, "n8n_parameters", "telegram values missing", environment=environment.name,
             error_code="telegram_missing")
        raise N8nError("n8n needs the Telegram values of " + environment.name + " and they are not stored yet. Add these "
                       "lines to credentials.env and rerun (nothing was applied): " + ", ".join(v + "=<value>" for v in missing))
    return writes


def preflight(environment, env, token: str, chat_id: str, runner=access.default_runner) -> None:
    """Read-only checks done before anything is applied."""
    _log(logging.DEBUG, "n8n_preflight", "start", environment=environment.name)
    _telegram(environment, env, token, chat_id, runner)
    _log(logging.INFO, "n8n_preflight", "ok", environment=environment.name)


def ensure_parameters(environment, env, token: str, chat_id: str, runner=access.default_runner,
                      emit: Callable[[str], None] = print) -> None:
    """Idempotent: creates the missing generated values (never rotates) and stores the Telegram values."""
    telegram = _telegram(environment, env, token, chat_id, runner)
    created = 0
    for key, generate in GENERATED.items():
        if read_parameter(environment, env, key, runner) is None:
            _put(environment, env, key, generate(), False, runner)
            created += 1
    for key, value in telegram.items():
        _put(environment, env, key, value, True, runner)
    emit("OK n8n parameters of " + environment.name + " ready (" + str(created + len(telegram)) + " written)")


def load_digests(repo_root: str, environment: str) -> Dict[str, str]:
    """The three n8n digests of .sumak/digests-<env>.json, or {} unless all are present and well formed."""
    path = os.path.join(repo_root, ".sumak", "digests-" + environment + ".json")
    try:
        with open(path, "r", encoding="utf-8") as fh:
            data = json.load(fh)
        found = {n: data[n] for n in IMAGE_NAMES}
        if all(DIGEST_RE.match(v) for v in found.values()):
            return found
    except (OSError, ValueError, KeyError, TypeError):
        _log(logging.DEBUG, "n8n_digests", "no usable n8n digests", environment=environment)
    return {}


def images_present(environment, env, digests: Dict[str, str], runner=access.default_runner) -> bool:
    if not digests:
        return False
    for name, digest in digests.items():
        res = _aws(environment, env, ["ecr", "describe-images", "--repository-name", "sumak/" + environment.name + "/" + name,
                                      "--image-ids", "imageDigest=" + digest], runner)
        if res.returncode != 0:
            _log(logging.WARNING, "n8n_images", "image not in ECR; it will be rebuilt", environment=environment.name, image=name)
            return False
    return True
