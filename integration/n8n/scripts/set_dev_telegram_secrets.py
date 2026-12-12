#!/usr/bin/env python3
"""Set the Telegram values of one environment with hidden input and restart n8n through SSM."""

from __future__ import annotations

import argparse
import getpass
import json
import subprocess
import sys
import warnings

from n8n_ssm import PROFILES, provisioning, put_secret


def run(profile: str, *args: str) -> None:
    subprocess.run(
        ["aws", "--profile", profile, "--region", "us-east-1", *args],
        check=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--instance-id", help="restart an existing host after rotation")
    parser.add_argument("--environment", choices=sorted(PROFILES), default="dev")
    parser.add_argument("--profile", help="defaults to the profile that hosts the environment")
    arguments = parser.parse_args()
    profile = arguments.profile or PROFILES[arguments.environment]
    prefix = f"/sumak/{arguments.environment}/n8n"
    try:
        with provisioning(arguments.environment, profile, "n8n.telegram"), warnings.catch_warnings():
            warnings.simplefilter("error", getpass.GetPassWarning)
            token = getpass.getpass("Telegram bot token: ").strip()
            chat_id = getpass.getpass("Synthetic test chat ID: ").strip()
            if not token or not chat_id.removeprefix("-").isdigit():
                raise ValueError("Invalid Telegram settings")
            put_secret(profile, f"{prefix}/telegram-bot-token", token)
            put_secret(profile, f"{prefix}/telegram-test-chat-id", chat_id)
            if arguments.instance_id:
                run(profile, "ssm", "send-command", "--instance-ids", arguments.instance_id,
                    "--document-name", "AWS-RunShellScript", "--parameters",
                    json.dumps({"commands": ["sudo systemctl restart sumak-n8n.service"]}), "--output", "text")
    except RuntimeError:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
