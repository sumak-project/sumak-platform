"""Render (never execute) the in-place n8n host update that enables "Connect with Telegram" (SCRUM-305).

Input: the `bootstrap_script` output of the environment's n8n Terraform root (file argument or stdin). Output: a shell
script for SSM Run Command that replaces only the compose file, start.sh, the workflows and the secrets helper, then
recreates the n8n container alone. PostgreSQL, nginx (and the appended QA browser proxy) are not touched and the
instance is never replaced. It holds parameter names only, no secret.
"""
from datetime import datetime, timezone
import json
import logging
import os
from pathlib import Path
import re
import sys
import uuid

LOG = logging.getLogger("sumak.qa.n8n_link_update")
HOST_DIR = "/opt/sumak/n8n"
TARGETS = (
    HOST_DIR + "/docker-compose.yml",
    HOST_DIR + "/start.sh",
    "/opt/sumak/workflows/sumak-notify-telegram.json",
    "/opt/sumak/workflows/sumak-telegram-link.json",
)
SECRETS_HELPER = "/usr/local/bin/sumak-n8n-secrets"


def render(bootstrap: str) -> str:
    """Raises ValueError when the input is not a current bootstrap script."""
    writes = {}
    for target in TARGETS:
        found = re.findall(r"(?m)^echo '[A-Za-z0-9+/=]+' \| base64 -d(?: \| gzip -d)? > " + re.escape(target) + "$",
                           bootstrap)
        if len(found) != 1:
            raise ValueError("bootstrap script has no single write of " + target)
        writes[target] = found[0]
    helper = re.search(r"(?ms)^cat > " + re.escape(SECRETS_HELPER) + r" <<'EOF'\n.*?^EOF$", bootstrap)
    if not helper or "telegram-link-url" not in helper.group(0):
        raise ValueError("bootstrap script has no Telegram link secrets helper; apply the n8n root first")
    compose = TARGETS[0]
    # A compose file rendered without this environment's image digests would swap the running images.
    check = writes[compose].replace("> " + compose, '> "$new"')
    return "\n".join([
        "set -eu",
        "cd " + HOST_DIR,
        "new=$(mktemp)",
        "trap 'rm -f \"$new\"' EXIT",
        check,
        "if [ \"$(grep -E '^ +image:' docker-compose.yml)\" != \"$(grep -E '^ +image:' \"$new\")\" ]; then",
        "  echo 'ERROR image references differ from the running host; nothing was changed' >&2",
        "  exit 1",
        "fi",
        *(writes[t] for t in TARGETS),
        "chmod 0644 " + " ".join(TARGETS[1:]),
        helper.group(0),
        "chmod 0700 " + SECRETS_HELPER,
        SECRETS_HELPER,
        "export DOCKER_CONFIG=/run/sumak-n8n/docker",
        "/usr/local/bin/sumak-n8n-registry-login >/dev/null",
        "docker compose --env-file /run/sumak-n8n/compose.env up -d --no-deps --force-recreate n8n",
        "echo 'n8n recreated with the Telegram link workflow'",
        "",
    ])


def _emit(level: int, message: str) -> None:
    LOG.log(level, json.dumps(dict(
        timestamp=datetime.now(timezone.utc).isoformat(), level=logging.getLevelName(level), service="sumak-qa",
        version=os.getenv("APP_VERSION", "unknown"), environment="qa", operation="qa.n8n_link.render",
        correlation_id=str(uuid.uuid4()), trace_id=None, span_id=None, message=message)))


def main(args) -> int:
    logging.basicConfig(format="%(message)s", level=logging.INFO, stream=sys.stderr)
    try:
        text = Path(args[0]).read_text(encoding="utf-8") if args else sys.stdin.read()
        script = render(text)
    except (OSError, ValueError) as exc:
        _emit(logging.ERROR, str(exc))
        return 1
    _emit(logging.INFO, "host update rendered")
    sys.stdout.write(script)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
