#!/usr/bin/env python3
"""Create missing DEV n8n SecureString parameters without printing their values."""

from __future__ import annotations

import argparse
import secrets
import subprocess
import sys

PREFIX = "/sumak/dev/n8n"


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
    parser.add_argument("--profile", default="sumak-dev-integration")
    arguments = parser.parse_args()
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
            name = f"{PREFIX}/{suffix}"
            if not exists(arguments.profile, name):
                put(arguments.profile, name, value)
        print("DEV n8n SecureString parameter names are ready; no values were displayed.")
    except RuntimeError as error:
        print(str(error), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
