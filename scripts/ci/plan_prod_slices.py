#!/usr/bin/env python3
"""Plan and build the staged qa-to-prod content slices (ADR-0023).

A slice is a set of paths whose content is copied from the qa tree (not history) on
top of the previous slice. Slices follow dependency order (CI and config, libraries,
contracts, services, platform, apps, infrastructure, scripts, tests, documentation,
evidence), each holds at most `--limit` files, and areas are split by path when they
are larger. After the last slice the prod tree equals the qa tree.

  plan_prod_slices.py                 # print the table
  plan_prod_slices.py --json          # machine-readable plan
  plan_prod_slices.py --build         # create local branches promote/prod-NN (no push)
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import subprocess
import sys
import tempfile
from typing import Sequence

LOG = logging.getLogger("plan_prod_slices")
DEFAULT_LIMIT = 75
GATE_FILE = ".github/workflows/prod-promotion-gate.yml"
# Slice 00 (bootstrap exception) also carries the provenance workflow: a PR to prod runs the
# workflows that prod already has, so the fix that skips the legacy check must be in slice 00.
PROVENANCE_FILE = ".github/workflows/qa-provenance.yml"
BOOTSTRAP_FILES = (GATE_FILE, PROVENANCE_FILE)

# (objective, path prefixes) in dependency order; the first matching rule wins and
# unmatched paths fall into the last "other" area.
AREAS: list[tuple[str, tuple[str, ...]]] = [
    ("CI, build and release configuration", (".github/", "config/", "gradle", "scripts/ci/", "build-logic/", ".opencode/", "build.gradle", "settings.gradle", "gradle.properties", ".gitignore", ".editorconfig", "sonar-project.properties")),
    ("Shared libraries", ("libs/",)),
    ("Contracts", ("contracts/", "packages/")),
    ("identity and config services", ("services/identity-svc/", "services/config-svc/")),
    ("citizen-profile service", ("services/citizen-profile-svc/",)),
    ("notification service", ("services/notification-svc/",)),
    ("geo, incident and works services", ("services/geo-svc/", "services/incident-svc/", "services/works-svc/")),
    ("other service skeletons", ("services/",)),
    ("Gateway, BFFs, functions, workers, jobs", ("platform/", "functions/", "workers/", "jobs/", "geo-wasm/")),
    ("Web and mobile clients", ("apps/",)),
    ("n8n integration", ("integration/",)),
    ("Infrastructure code (modules, k8s, helm, keycloak, local)", ("infra/modules/", "infra/k8s/", "infra/helm/", "infra/keycloak/", "infra/images/", "infra/tools/", "infra/local/", "infra/accounts-map.yaml")),
    ("Operator scripts", ("scripts/", "sumak", "credentials.example")),
    ("Tests", ("tests/",)),
    ("Architecture and repository documents", ("architecture/", "AGENTS.md", "CLAUDE.md", "README.md", "opencode.json")),
    ("Account maps and evidence records", ("infra/accounts/", "infra/evidence/")),
]


def area_of(path: str) -> int:
    for index, (_, prefixes) in enumerate(AREAS):
        if any(path.startswith(prefix) for prefix in prefixes):
            return index
    return len(AREAS) - 1


def partition(paths: Sequence[str], limit: int = DEFAULT_LIMIT) -> list[dict]:
    """Group paths into dependency-ordered slices of at most `limit` files."""
    groups: dict[int, list[str]] = {}
    for path in sorted(paths):
        if path in BOOTSTRAP_FILES:
            continue  # slice 00 (bootstrap exception) carries them
        groups.setdefault(area_of(path), []).append(path)
    slices: list[dict] = []
    current: list[str] = []
    labels: list[str] = []

    def flush() -> None:
        nonlocal current, labels
        if current:
            slices.append({"slice": len(slices) + 1, "objective": " + ".join(labels),
                           "files": len(current), "paths": current})
        current, labels = [], []

    for index in sorted(groups):
        files = groups[index]
        label = AREAS[index][0]
        if len(files) > limit:
            flush()
            parts = -(-len(files) // limit)
            size = -(-len(files) // parts)
            for part in range(parts):
                chunk = files[part * size:(part + 1) * size]
                slices.append({"slice": len(slices) + 1,
                               "objective": f"{label} ({part + 1}/{parts})",
                               "files": len(chunk), "paths": chunk})
            continue
        if len(current) + len(files) > limit:
            flush()
        current.extend(files)
        labels.append(label)
    flush()
    LOG.info("%d paths planned in %d slices (limit %d)", len(paths), len(slices), limit)
    return slices


def git(*args: str, env: dict | None = None) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True,
                          env=env).stdout


def changed_paths(prod: str, qa: str) -> list[str]:
    out = git("diff", "--name-only", "--no-renames", "-z", prod, qa)
    return [p for p in out.split("\0") if p]


def build_branches(slices: list[dict], prod: str, qa: str) -> list[tuple[str, str]]:
    """Create local branches promote/prod-NN; slice 00 holds only the bootstrap files."""
    entries = {}
    for line in git("ls-tree", "-r", "-z", qa).split("\0"):
        if line:
            meta, path = line.split("\t", 1)
            mode, _, sha = meta.split()
            entries[path] = (mode, sha)
    parent = git("rev-parse", prod).strip()
    plan = [{"slice": 0, "objective": "Gate workflow bootstrap exception", "paths": list(BOOTSTRAP_FILES)}, *slices]
    built = []
    for item in plan:
        with tempfile.TemporaryDirectory() as temp:
            env = dict(os.environ, GIT_INDEX_FILE=os.path.join(temp, "index"))
            git("read-tree", parent, env=env)
            for path in item["paths"]:
                if path in entries:
                    mode, sha = entries[path]
                    git("update-index", "--add", "--cacheinfo", f"{mode},{sha},{path}", env=env)
                else:
                    git("update-index", "--force-remove", path, env=env)
            tree = git("write-tree", env=env).strip()
        message = (f"chore(promotion): promote qa content slice {item['slice']:02d} [SCRUM-348]\n\n"
                   f"{item['objective']}")
        commit = git("commit-tree", tree, "-p", parent, "-m", message).strip()
        branch = f"promote/prod-{item['slice']:02d}"
        git("branch", "-f", branch, commit)
        LOG.info("branch %s -> %s", branch, commit[:8])
        built.append((branch, commit))
        parent = commit
    final = git("rev-parse", f"{parent}^{{tree}}").strip()
    if final != git("rev-parse", f"{qa}^{{tree}}").strip():
        raise SystemExit("the last slice tree differs from the qa tree")
    return built


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--prod", default="origin/prod")
    parser.add_argument("--qa", default="origin/qa")
    parser.add_argument("--limit", type=int, default=DEFAULT_LIMIT)
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--build", action="store_true")
    args = parser.parse_args(argv)
    logging.basicConfig(level=logging.INFO, stream=sys.stderr, format="%(levelname)s %(message)s")
    paths = changed_paths(args.prod, args.qa)
    slices = partition(paths, args.limit)
    if args.build:
        build_branches(slices, args.prod, args.qa)
    if args.json:
        print(json.dumps([{k: v for k, v in s.items() if k != "paths"} for s in slices], indent=2))
    else:
        print("slice  branch           files  objective")
        print(f"{0:>5}  promote/prod-00      {len(BOOTSTRAP_FILES)}  Gate workflow bootstrap exception")
        for item in slices:
            print(f"{item['slice']:>5}  promote/prod-{item['slice']:02d}  {item['files']:>5}  {item['objective']}")
        print(f"total: {len(slices) + 1} slices including slice 00; cap {args.limit} files; {len(paths)} paths")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
