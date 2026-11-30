#!/usr/bin/env python3
"""Create missing n8n SecureString parameters of one environment without printing their values.

DEV (default) and PROD get the host and notification parameters. QA is served by the DEV host,
so it gets only its own webhook secrets and Telegram placeholders.
"""

from __future__ import annotations

import argparse
import secrets
import subprocess
import sys

PROFILES = {"dev": "sumak-dev-integration", "qa": "sumak-dev-integration", "prod": "sumak-prod-core"}
HOST_ONLY = ("postgres-password", "encryption-key")


def aws(profile: str, *args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["aws", "--profile", profile, "--region", "us-east-1", *args],
        check=False,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.PIPE,
        text=True,
    )


def exists(profile: str, name: str) -> bool:
    result = aws(profile, "ssm", "get-parameter", "--name", name)
    if result.returncode == 0:
        return True
    if "ParameterNotFound" in result.stderr:
        return False
    raise RuntimeError(f"could not check {name}")


def put(profile: str, name: str, value: str) -> None:
    result = aws(
        profile, "ssm", "put-parameter", "--name", name, "--type", "SecureString",
        "--value", value, "--overwrite",
    )
    if result.returncode:
        raise RuntimeError(f"could not create {name}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--environment", choices=sorted(PROFILES), default="dev")
    parser.add_argument("--profile", help="defaults to the profile that hosts the environment")
    arguments = parser.parse_args()
    profile = arguments.profile or PROFILES[arguments.environment]
    prefix = f"/sumak/{arguments.environment}/n8n"
    generated = {
        "postgres-password": secrets.token_urlsafe(32),
        "encryption-key": secrets.token_urlsafe(48),
        "webhook-credential": secrets.token_hex(32),
        "webhook-hmac-key": secrets.token_hex(32),
        "telegram-bot-token": "__UNSET__",
        "telegram-test-chat-id": "__UNSET__",
    }
    try:
        for suffix, value in generated.items():
            if arguments.environment == "qa" and suffix in HOST_ONLY:
                continue
            name = f"{prefix}/{suffix}"
            if not exists(profile, name):
                put(profile, name, value)
        print(f"{prefix} SecureString parameters are ready; no values were displayed.")
    except RuntimeError as error:
        print(str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
