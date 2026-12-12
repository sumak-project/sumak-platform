import importlib.util
import json
import pathlib
import sys
import tempfile
import unittest
from unittest import mock

ROOT = pathlib.Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "integration/n8n/scripts"
sys.path.insert(0, str(SCRIPTS))

import n8n_ssm  # noqa: E402


def load_script(name):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


telegram = load_script("set_dev_telegram_secrets")
bootstrap = load_script("bootstrap_dev_ssm_secrets")


class SharedSsmTests(unittest.TestCase):
    def test_put_secret_uses_stdin_cli_input_json_and_suppresses_stderr(self):
        with mock.patch.object(n8n_ssm.subprocess, "run") as run:
            n8n_ssm.put_secret("synthetic-profile", "/sumak/dev/n8n/key",
                               "synthetic-secret", overwrite=False)
        args, kwargs = run.call_args
        self.assertEqual(args[0][-2:], ["--cli-input-json", "file:///dev/stdin"])
        self.assertEqual(kwargs["input"], json.dumps({
            "Name": "/sumak/dev/n8n/key", "Value": "synthetic-secret",
            "Type": "SecureString", "Overwrite": False,
        }))
        self.assertIs(kwargs["stderr"], n8n_ssm.subprocess.DEVNULL)
        self.assertNotIn("synthetic-secret", " ".join(args[0]))

    def test_verify_rejects_wrong_profile_without_external_call(self):
        with mock.patch.object(n8n_ssm.subprocess, "run") as run:
            with self.assertRaisesRegex(RuntimeError, "wrong profile"):
                n8n_ssm.verify("qa", "wrong-profile")
        run.assert_not_called()

    def test_verify_rejects_account_mismatch(self):
        result = mock.Mock(stdout="000000000000\n")
        with mock.patch.object(n8n_ssm.subprocess, "run", return_value=result) as run:
            with self.assertRaisesRegex(RuntimeError, "wrong account"):
                n8n_ssm.verify("qa", n8n_ssm.PROFILES["qa"])
        self.assertIn("sts", run.call_args.args[0])
        self.assertIs(run.call_args.kwargs["stderr"], n8n_ssm.subprocess.DEVNULL)

    def test_verify_accepts_matching_account(self):
        result = mock.Mock(stdout=n8n_ssm.ACCOUNTS["qa"] + "\n")
        with mock.patch.object(n8n_ssm.subprocess, "run", return_value=result):
            n8n_ssm.verify("qa", n8n_ssm.PROFILES["qa"])

    def test_accounts_come_from_the_accounts_map(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "accounts-map.yaml"
            path.write_text('accounts:\n  - name: a\n    profile: sumak-qa\n    accountId: "000011112222"\n'
                            '  - name: b\n    profile: sumak-prod-core\n    accountId: PENDING_ASSIGNMENT\n')
            self.assertEqual(n8n_ssm.mapped_account("sumak-qa", path), "000011112222")
            self.assertIsNone(n8n_ssm.mapped_account("sumak-prod-core", path))
        self.assertTrue(all(n8n_ssm.ACCOUNTS.values()), n8n_ssm.ACCOUNTS)
        source = (SCRIPTS / "n8n_ssm.py").read_text(encoding="utf-8")
        self.assertNotRegex(source, r"\d{12}\"")

    def test_provisioning_helpers_use_shared_verification_and_put(self):
        for helper in (telegram, bootstrap):
            with self.subTest(helper=helper.__name__):
                source = (SCRIPTS / f"{helper.__name__}.py").read_text(encoding="utf-8")
                self.assertIn("from n8n_ssm import PROFILES, provisioning, put_secret", source)
                self.assertIn("with provisioning(", source)
                self.assertIn("put_secret(", source)

    def test_telegram_helper_provisioning_and_secret_writes_are_mocked(self):
        logs = []
        with mock.patch.object(telegram, "provisioning") as provision, \
                mock.patch.object(telegram, "put_secret") as put, \
                mock.patch.object(telegram.getpass, "getpass", side_effect=["synthetic-token", "-12345"]), \
                mock.patch.object(sys, "argv", ["set-secrets", "--environment", "qa"]), \
                mock.patch("builtins.print", side_effect=lambda value: logs.append(str(value))):
            provision.return_value.__enter__.return_value = None
            self.assertEqual(telegram.main(), 0)
        provision.assert_called_once_with("qa", n8n_ssm.PROFILES["qa"], "n8n.telegram")
        self.assertEqual(put.call_count, 2)
        self.assertNotIn("synthetic-token", "\n".join(logs))
        put.assert_any_call(n8n_ssm.PROFILES["qa"], "/sumak/qa/n8n/telegram-bot-token", "synthetic-token")
        put.assert_any_call(n8n_ssm.PROFILES["qa"], "/sumak/qa/n8n/telegram-test-chat-id", "-12345")

    def test_bootstrap_skips_existing_secrets_and_requests_no_overwrite(self):
        with mock.patch.object(bootstrap, "exists", side_effect=[False, False, False, False]), \
                mock.patch.object(bootstrap, "put_secret") as put:
            with mock.patch.object(bootstrap, "provisioning"):
                with mock.patch.object(sys, "argv", ["bootstrap", "--environment", "qa"]):
                    self.assertEqual(bootstrap.main(), 0)
        self.assertEqual(put.call_count, 4)
        self.assertTrue(all(call.kwargs == {"overwrite": False} for call in put.call_args_list))

if __name__ == "__main__":
    unittest.main()
