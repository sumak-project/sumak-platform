"""Account IDs live only in infra/accounts-map.yaml (SCRUM-242)."""
import json
import logging
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "infra/accounts"))
import sync_accounts  # noqa: E402


class AccountMapTests(unittest.TestCase):
    def test_qa_files_agree_with_the_map(self):
        result = subprocess.run(
            [sys.executable, str(ROOT / "infra/accounts/sync_accounts.py"), "check"],
            capture_output=True, text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_drift_is_detected_and_other_accounts_are_ignored(self):
        qa = sync_accounts.load_accounts()["sumak-qa"]
        self.assertRegex(qa, r"^\d{12}$")
        other = "999999999999"
        self.assertEqual(sync_accounts.ID.findall(f"a {other} b {qa}"), [other, qa])

    def test_map_has_a_qa_account(self):
        self.assertIn("sumak-qa", sync_accounts.load_accounts())

    def test_prod_check_exits_zero(self):
        result = subprocess.run(
            [sys.executable, str(ROOT / "infra/accounts/sync_accounts.py"), "check", "--env", "prod"],
            capture_output=True, text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_envs_cover_qa_and_prod_with_a_prod_account_id(self):
        self.assertIn("qa", sync_accounts.ENVS)
        self.assertIn("prod", sync_accounts.ENVS)
        name, _ = sync_accounts.ENVS["prod"]
        self.assertRegex(sync_accounts.load_accounts()[name], r"^\d{12}$")

    def test_prod_drift_reported_and_apply_is_idempotent(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            target = root / "config/prod/app.yaml"
            target.parent.mkdir(parents=True)
            target.write_text("account: 111111111111\n", encoding="utf-8")
            good = "222222222222"
            with mock.patch.object(sync_accounts, "ROOT", root):
                drift = sync_accounts.process("prod", good, write=False)
                self.assertEqual(len(drift), 1)
                self.assertIn("111111111111 != " + good, drift[0])
                self.assertEqual(target.read_text(), "account: 111111111111\n")
                sync_accounts.process("prod", good, write=True)
                first = target.read_text(encoding="utf-8")
                self.assertEqual(first, f"account: {good}\n")
                sync_accounts.process("prod", good, write=True)
                self.assertEqual(target.read_text(encoding="utf-8"), first)
                self.assertEqual(sync_accounts.process("prod", good, write=False), [])

    def test_json_formatter_emits_required_keys_and_no_fatal(self):
        record = logging.LogRecord("x", logging.WARNING, __file__, 1, "hello %s", ("w",), None)
        entry = json.loads(sync_accounts.JsonFormatter().format(record))
        required = {"timestamp", "level", "service", "version", "environment",
                    "message", "correlation_id", "operation"}
        self.assertTrue(required <= set(entry), required - set(entry))
        self.assertEqual(entry["message"], "hello w")
        self.assertEqual(entry["level"], "WARNING")
        for lvl in (logging.DEBUG, logging.INFO, logging.WARNING, logging.ERROR):
            r = logging.LogRecord("x", lvl, __file__, 1, "m", (), None)
            self.assertNotEqual(json.loads(sync_accounts.JsonFormatter().format(r))["level"], "FATAL")
        self.assertNotIn("FATAL", json.dumps(entry))


if __name__ == "__main__":
    unittest.main()
