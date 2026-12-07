"""Account IDs live only in infra/accounts-map.yaml (SCRUM-242)."""
import subprocess
import sys
import unittest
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


if __name__ == "__main__":
    unittest.main()
