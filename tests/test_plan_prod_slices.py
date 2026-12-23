#!/usr/bin/env python3
"""Tests for the staged PROD promotion slice planner (ADR-0023)."""

from __future__ import annotations

import importlib.util
import subprocess
import os
import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "scripts/ci/plan_prod_slices.py"
SPEC = importlib.util.spec_from_file_location("plan_prod_slices", SCRIPT)
planner = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(planner)


class PartitionTest(unittest.TestCase):
    def test_slices_respect_the_cap_and_cover_every_path_once(self):
        paths = [f"services/notification-svc/f{i}.java" for i in range(160)] + \
                [f"libs/sumak-x/f{i}.java" for i in range(10)] + ["tests/test_a.py"]
        result = planner.partition(paths, limit=75)
        self.assertTrue(all(s["files"] <= 75 for s in result))
        covered = [p for s in result for p in s["paths"]]
        self.assertEqual(sorted(covered), sorted(paths))

    def test_dependency_order_libs_before_services_before_tests(self):
        result = planner.partition(["tests/t.py", "services/identity-svc/a", "libs/x/a", ".github/workflows/a.yml"])
        order = [s["paths"][0] for s in result]
        self.assertEqual(order, [".github/workflows/a.yml"])
        joined = [p for s in result for p in s["paths"]]
        self.assertEqual(joined, [".github/workflows/a.yml", "libs/x/a", "services/identity-svc/a", "tests/t.py"])

    def test_gate_file_is_left_to_slice_zero(self):
        result = planner.partition([planner.GATE_FILE, "libs/x/a"])
        self.assertEqual([p for s in result for p in s["paths"]], ["libs/x/a"])

    def test_provenance_workflow_is_left_to_slice_zero(self):
        result = planner.partition([planner.PROVENANCE_FILE, "libs/x/a"])
        self.assertEqual([p for s in result for p in s["paths"]], ["libs/x/a"])

    def test_small_adjacent_areas_share_a_slice(self):
        result = planner.partition(["libs/a/1", "contracts/protobuf/1"])
        self.assertEqual(len(result), 1)
        self.assertIn("Shared libraries", result[0]["objective"])


class BuildBranchesTest(unittest.TestCase):
    def test_last_slice_tree_equals_qa_tree(self):
        with tempfile.TemporaryDirectory() as temp:
            def git(*args):
                return subprocess.run(["git", "-C", temp, "-c", "user.name=t", "-c", "user.email=t@t.invalid", *args],
                                      check=True, capture_output=True, text=True).stdout.strip()
            git("init", "-q", "-b", "prod")
            (Path(temp) / "old.txt").write_text("old")
            git("add", "."); git("commit", "-q", "-m", "prod")
            git("checkout", "-q", "-b", "qa")
            (Path(temp) / "libs").mkdir()
            (Path(temp) / "libs/a.txt").write_text("a")
            (Path(temp) / "old.txt").unlink()
            (Path(temp) / planner.GATE_FILE).parent.mkdir(parents=True)
            (Path(temp) / planner.GATE_FILE).write_text("gate")
            git("add", "-A"); git("commit", "-q", "-m", "qa")
            identity = {"GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t.invalid",
                        "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t.invalid"}
            cwd = os.getcwd()
            os.chdir(temp)
            try:
                with patch.dict(os.environ, identity):
                    paths = planner.changed_paths("prod", "qa")
                    built = planner.build_branches(planner.partition(paths), "prod", "qa")
            finally:
                os.chdir(cwd)
            self.assertEqual([b for b, _ in built], ["promote/prod-00", "promote/prod-01"])
            self.assertEqual(git("rev-parse", "promote/prod-01^{tree}"), git("rev-parse", "qa^{tree}"))
            self.assertEqual(git("diff", "--name-only", "prod", "promote/prod-00"), planner.GATE_FILE)


if __name__ == "__main__":
    unittest.main()
