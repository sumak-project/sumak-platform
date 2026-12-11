#!/usr/bin/env python3
"""Keep AWS account IDs in one place (SCRUM-242).

`infra/accounts-map.yaml` is the single source of truth. This tool rewrites
(`apply`) or verifies (`check`) every account-bound literal of an environment:
Terraform `allowed_account_ids`, state bucket names, role ARNs, ECR registries
and deploy-script guards. Historical evidence files are never touched.

    python3 infra/accounts/sync_accounts.py check [--env qa|prod]
    python3 infra/accounts/sync_accounts.py apply --env prod

It never reads or writes credentials and never calls AWS.
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MAP = ROOT / "infra/accounts-map.yaml"
LOG = logging.getLogger("sync_accounts")
ID = re.compile(r"(?<!\d)\d{12}(?!\d)")

# env -> (map account name, globs scoped to that environment)
ENVS = {
    "qa": (
        "sumak-qa",
        (
            "infra/accounts/sumak-qa/**/*.tf",
            "infra/accounts/sumak-qa/**/*.md",
            "config/qa/*.yaml",
            "scripts/qa/*.sh",
        ),
    ),
    "prod": (
        "sumak-prod-core",
        (
            "infra/accounts/sumak-prod-core/**/*.tf",
            "infra/accounts/sumak-prod-core/**/*.md",
            "config/prod/*.yaml",
            "scripts/prod/*.sh",
        ),
    ),
}
# Operator-supplied inputs that name resources living in a specific account.
EXCLUDED = ("operator.auto.tfvars",)
# Lines of shared multi-environment scripts: only the line of the env is rewritten.
LINE_RULES = {
    "qa": (
        ("scripts/security/entry_certificate.sh", re.compile(r"^\s*qa\)")),
        ("scripts/security/entry_certificate_acme.sh", re.compile(r"^\s*qa\)")),
    ),
}


class JsonFormatter(logging.Formatter):
    """One JSON object per line with the field scheme of AGENTS.md (Logging standard)."""

    def format(self, record: logging.LogRecord) -> str:
        entry = {
            "timestamp": datetime.fromtimestamp(record.created, timezone.utc).isoformat(),
            "level": record.levelname,
            "service": "sync-accounts",
            "version": "1",
            "environment": os.environ.get("SUMAK_ENV", "local"),
            "message": record.getMessage(),
            "correlation_id": os.environ.get("CORRELATION_ID", ""),
            "operation": getattr(record, "operation", "sync_accounts"),
        }
        return json.dumps(entry, separators=(",", ":"))


def load_accounts(path: Path = MAP) -> dict[str, str]:
    """Return {account name: 12-digit id} for the entries that have one."""
    accounts, name = {}, None
    for line in path.read_text(encoding="utf-8").splitlines():
        m = re.match(r"\s*-\s*name:\s*(\S+)", line)
        if m:
            name = m.group(1)
            continue
        m = re.match(r'\s*accountId:\s*"?(\d{12})"?\s*$', line)
        if m and name:
            accounts[name] = m.group(1)
    return accounts


def targets(env: str) -> list[Path]:
    _, globs = ENVS[env]
    files = {p for g in globs for p in ROOT.glob(g) if p.is_file()}
    return sorted(p for p in files if ".terraform" not in p.parts and p.name not in EXCLUDED)


def process(env: str, account_id: str, write: bool, others: frozenset = frozenset()) -> list[str]:
    """Return a list of drift descriptions; rewrite files when `write`.

    IDs of other mapped accounts (cross-account references) are left alone."""
    drift = []
    sub = lambda m: m.group(0) if m.group(0) in others else account_id
    rules = [(ROOT / rel, rx) for rel, rx in LINE_RULES.get(env, ())]
    for path in targets(env) + [p for p, _ in rules]:
        rx = next((r for p, r in rules if p == path), None)
        text = path.read_text(encoding="utf-8")
        out = []
        for line in text.splitlines(keepends=True):
            if rx is None or rx.match(line):
                line = ID.sub(sub, line) if write else line
                if not write:
                    for found in ID.findall(line):
                        if found != account_id and found not in others:
                            drift.append(f"{path.relative_to(ROOT)}: {found} != {account_id}")
            out.append(line)
        new = "".join(out)
        if write and new != text:
            path.write_text(new, encoding="utf-8")
            LOG.info("rewrote %s", path.relative_to(ROOT))
    return drift


def main(argv: list[str] | None = None) -> int:
    handler = logging.StreamHandler()
    handler.setFormatter(JsonFormatter())
    logging.basicConfig(level=logging.INFO, handlers=[handler], force=True)
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=("check", "apply"))
    parser.add_argument("--env", choices=sorted(ENVS), default=None)
    args = parser.parse_args(argv)
    accounts = load_accounts()
    drift: list[str] = []
    for env in [args.env] if args.env else sorted(ENVS):
        name, _ = ENVS[env]
        account_id = accounts.get(name)
        if account_id is None:
            LOG.error("account %s has no 12-digit accountId in %s", name, MAP.name)
            return 2
        LOG.info("%s %s -> %s (%s)", args.command, env, name, account_id)
        others = frozenset(v for k, v in accounts.items() if k != name)
        drift += process(env, account_id, args.command == "apply", others)
    for item in drift:
        LOG.warning("drift: %s", item)
    if args.command == "check" and drift:
        LOG.error("%d account literal(s) disagree with %s; run apply", len(drift), MAP.name)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
