#!/usr/bin/env python3
"""Compute the staged qa-to-prod slice boundaries (ADR-0023).

Every slice head is an ancestor of the qa tip, and each slice is the largest
consecutive chunk of qa history whose tree diff against the previous slice head
stays within the file limit. Cuts only happen at commit boundaries, so a commit
is never split. The final slice ends at the qa tip. A single commit that alone
exceeds the limit becomes its own slice and is flagged as oversize.
"""

from __future__ import annotations

import argparse
import json
import logging
import subprocess
import sys
from typing import Callable, Sequence

LOG = logging.getLogger("plan_prod_slices")
DEFAULT_LIMIT = 75


def plan_slices(
    candidates: Sequence[str],
    start: str,
    files_added: Callable[[Sequence[str], str], int],
    commits_added: Callable[[Sequence[str], str], int],
    limit: int = DEFAULT_LIMIT,
) -> list[dict]:
    """Greedy chunking of candidate commits (oldest first) into slices.

    `files_added(heads, commit)` is the number of files a pull request from `commit`
    would show once every earlier slice head is in prod; `commits_added` counts the
    commits it would bring.
    """
    slices: list[dict] = []
    heads = [start]
    position = 0
    while position < len(candidates):
        best = None
        best_index = position
        for index in range(position, len(candidates)):
            commit = candidates[index]
            count = files_added(heads, commit)
            if count <= limit:
                best, best_index = (commit, count), index
            elif best is None:
                best, best_index = (commit, count), index
                break
            else:
                break
        commit, count = best
        slices.append({
            "slice": len(slices) + 1,
            "base": heads[-1],
            "head": commit,
            "files": count,
            "commits": commits_added(heads, commit),
            "oversize": count > limit,
        })
        LOG.info("slice %02d head=%s files=%d", len(slices), commit[:8], count)
        heads.append(commit)
        position = best_index + 1
    return slices


def git(*args: str) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prod", default="origin/prod")
    parser.add_argument("--qa", default="origin/qa")
    parser.add_argument("--limit", type=int, default=DEFAULT_LIMIT)
    parser.add_argument("--json", action="store_true", help="print JSON instead of a table")
    args = parser.parse_args(argv)
    logging.basicConfig(level=logging.INFO, stream=sys.stderr, format="%(levelname)s %(message)s")

    start = git("merge-base", args.prod, args.qa).strip()
    candidates = git("rev-list", "--reverse", "--date-order", f"{start}..{args.qa}").split()
    LOG.info("%d commits between %s and %s", len(candidates), start[:8], args.qa)

    def files_added(heads: Sequence[str], commit: str) -> int:
        base = git("merge-base", commit, *heads[-5:]).strip()
        return len(git("diff", "--name-only", base, commit).splitlines())

    def commits_added(heads: Sequence[str], commit: str) -> int:
        return int(git("rev-list", "--count", commit, "--not", *heads[-5:]).strip())

    slices = plan_slices(candidates, start, files_added, commits_added, args.limit)
    if slices and slices[-1]["head"] != candidates[-1]:
        LOG.error("the final slice does not reach the qa tip")
        return 1
    if args.json:
        print(json.dumps(slices, indent=2))
    else:
        print("slice  branch           head       files  commits  note")
        for item in slices:
            note = "OVERSIZE (single commit)" if item["oversize"] else ""
            print(f"{item['slice']:>5}  promote/prod-{item['slice']:02d}  {item['head'][:8]}  "
                  f"{item['files']:>5}  {item['commits']:>7}  {note}")
        print(f"total slices: {len(slices)}; limit: {args.limit} files")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
