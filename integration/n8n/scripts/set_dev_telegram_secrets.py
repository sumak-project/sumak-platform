#!/usr/bin/env python3
"""Set DEV Telegram placeholders with hidden input and restart n8n through SSM."""

from __future__ import annotations

import argparse
import getpass
import json
import subprocess
import sys

PREFIX = "/sumak/dev/n8n"


def run(profile: str, *args: str, stdin: str | None = None) -> None:
    subprocess.run(
        ["aws", "--profile", profile, "--region", "us-east-1", *args],
        check=True,
        stdout=subprocess.DEVNULL,
        input=stdin,
        text=True,
    )


def put_secret(profile: str, name: str, value: str) -> None:
    """Pass the value on stdin so it never appears in the process arguments."""
    request = {"Name": name, "Value": value, "Type": "SecureString", "Overwrite": True}
    run(profile, "ssm", "put-parameter", "--cli-input-json", "file:///dev/stdin",
        stdin=json.dumps(request))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--instance-id", required=True)
    parser.add_argument("--profile", default="sumak-dev-integration")
    arguments = parser.parse_args()
    token = getpass.getpass("Telegram bot token: ").strip()
    chat_id = getpass.getpass("Synthetic test chat ID: ").strip()
    if not token or not chat_id:
        print("Both values are required.", file=sys.stderr)
        return 2
    try:
        put_secret(arguments.profile, f"{PREFIX}/telegram-bot-token", token)
        put_secret(arguments.profile, f"{PREFIX}/telegram-test-chat-id", chat_id)
        run(arguments.profile, "ssm", "send-command", "--instance-ids", arguments.instance_id,
            "--document-name", "AWS-RunShellScript", "--parameters",
            "commands=sudo systemctl restart sumak-n8n.service", "--output", "text")
    except subprocess.CalledProcessError:
        print("Unable to update parameters or request the SSM restart.", file=sys.stderr)
        return 1
    print("Telegram parameters updated and an SSM restart was requested; no values were displayed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
