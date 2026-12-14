#!/usr/bin/env python3
"""Create missing host and webhook SecureStrings; inject Telegram separately."""

from __future__ import annotations

import argparse
import secrets
import subprocess
import sys

from n8n_ssm import PROFILES, provisioning, put_secret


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
    }
    try:
        with provisioning(arguments.environment, profile, "n8n.bootstrap"):
            for suffix, value in generated.items():
                name = f"{prefix}/{suffix}"
                if not exists(profile, name):
                    put_secret(profile, name, value, overwrite=False)
    except RuntimeError:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
