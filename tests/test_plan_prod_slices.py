#!/usr/bin/env python3
"""Tests for the staged PROD promotion slice planner (ADR-0023)."""

from __future__ import annotations

import importlib.util
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/ci/plan_prod_slices.py"
SPEC = importlib.util.spec_from_file_location("plan_prod_slices", SCRIPT)
planner = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(planner)


def fake(sizes):
    """Commits c1..cN where each adds `sizes[i]` files on a linear history."""
    names = [f"c{i + 1}" for i in range(len(sizes))]
    index = {name: i for i, name in enumerate(names)}
    index["base"] = -1

    def files_added(heads, commit):
        return sum(sizes[index[heads[-1]] + 1:index[commit] + 1])

    def commits_added(heads, commit):
        return index[commit] - index[heads[-1]]

    return names, files_added, commits_added


class PlanSlicesTest(unittest.TestCase):
    def test_slices_respect_the_limit_and_end_at_the_tip(self):
        names, files, commits = fake([30, 30, 30, 10, 40, 40, 5])
        result = planner.plan_slices(names, "base", files, commits, limit=75)
        self.assertEqual([s["head"] for s in result], ["c2", "c4", "c5", "c7"])
        self.assertEqual(result[-1]["head"], names[-1])
        self.assertTrue(all(s["files"] <= 75 for s in result))
        self.assertFalse(any(s["oversize"] for s in result))

    def test_every_commit_is_covered_exactly_once(self):
        names, files, commits = fake([20] * 10)
        result = planner.plan_slices(names, "base", files, commits, limit=75)
        self.assertEqual(sum(s["commits"] for s in result), len(names))
        self.assertEqual(sum(s["files"] for s in result), 200)

    def test_a_single_large_commit_is_its_own_flagged_slice(self):
        names, files, commits = fake([10, 200, 10])
        result = planner.plan_slices(names, "base", files, commits, limit=75)
        self.assertEqual([s["head"] for s in result], ["c1", "c2", "c3"])
        self.assertEqual([s["oversize"] for s in result], [False, True, False])

    def test_slices_chain_from_the_previous_head(self):
        names, files, commits = fake([50, 50, 50])
        result = planner.plan_slices(names, "base", files, commits, limit=75)
        self.assertEqual([s["base"] for s in result], ["base", "c1", "c2"])


if __name__ == "__main__":
    unittest.main()
