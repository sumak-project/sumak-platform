#!/usr/bin/env python3
"""Create the ignored local .env with new webhook secrets. Existing files are kept."""

import os
import pathlib
import secrets
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]


def main() -> int:
    target = ROOT / ".env"
    template = (ROOT / ".env.example").read_text(encoding="utf-8")
    for name in ("SUMAK_NOTIFY_WEBHOOK_CREDENTIAL", "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY"):
        template = template.replace(f"\n{name}=\n", f"\n{name}={secrets.token_hex(32)}\n")
    try:
        descriptor = os.open(target, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        print(f"{target} already exists; nothing changed")
        return 1
    with os.fdopen(descriptor, "w", encoding="utf-8") as output:
        output.write(template)
    print(f"created {target}; now set TELEGRAM_BOT_TOKEN and SUMAK_TELEGRAM_TEST_CHAT_ID")
    return 0


if __name__ == "__main__":
    sys.exit(main())
