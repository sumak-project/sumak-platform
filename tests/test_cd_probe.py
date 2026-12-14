"""Offline tests for the AWS deployment preflight probe."""

import contextlib
import io
import importlib.util
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, mock_open, patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts/ci"))
import cd_probe  # noqa: E402


class CdProbeTests(unittest.TestCase):
    account_id = "123456789012"
    credentials = {
        "AWS_ACCESS_KEY_ID": "AKIA_TEST_SECRET",
        "AWS_SECRET_ACCESS_KEY": "SECRET_TEST_VALUE",
        "AWS_SESSION_TOKEN": "SESSION_TEST_VALUE",
        "EXPECTED_AWS_ACCOUNT_ID": account_id,
    }

    def run_probe(self, *, response=None, error=None, env=None):
        completed = subprocess.CompletedProcess(
            args=["aws"], returncode=0 if error is None else 1,
            stdout=(response or {}).get("Account", ""),
            stderr="" if error is None else error,
        )
        run = Mock(return_value=completed)
        if env is None:
            env = self.credentials.copy()
        return env, run, completed

    def test_missing_credentials_return_false_without_calling_aws(self):
        for name in ("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN"):
            env = self.credentials.copy()
            env.pop(name)
            run = Mock()
            self.assertFalse(cd_probe.probe(env, run=run), name)
            run.assert_not_called()

    def test_expired_and_invalid_authentication_tokens_return_false(self):
        for code in ("ExpiredToken", "InvalidClientTokenId"):
            with self.subTest(code=code):
                env, run, completed = self.run_probe(error=f"({code}) rejected")
                completed.returncode = 255
                run.return_value = completed
                self.assertFalse(cd_probe.probe(env, run=run))
                run.assert_called_once()

    def test_other_sts_errors_raise_runtime_error(self):
        env, run, completed = self.run_probe(
            error="(AccessDenied) denied"
        )
        completed.returncode = 255
        run.return_value = completed
        with self.assertRaises(RuntimeError):
            cd_probe.probe(env, run=run)
        run.assert_called_once()

    def test_wrong_account_raises_runtime_error(self):
        env, run, _ = self.run_probe(response={"Account": "999999999999"})
        with self.assertRaises(RuntimeError):
            cd_probe.probe(env, run=run)
        run.assert_called_once()

    def test_valid_account_returns_true_and_uses_expected_identity_request(self):
        env, run, _ = self.run_probe(response={"Account": self.account_id})
        self.assertTrue(cd_probe.probe(env, run=run))
        run.assert_called_once()
        args, kwargs = run.call_args
        self.assertEqual(args[0][:3], ["aws", "sts", "get-caller-identity"])
        self.assertEqual(kwargs.get("env"), self.credentials)
        self.assertTrue(kwargs.get("capture_output"))
        self.assertTrue(kwargs.get("text"))
        self.assertEqual(kwargs.get("timeout"), 30)

    def test_cli_summary_and_output_redact_credentials(self):
        secret_values = tuple(self.credentials[key] for key in (
            "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN"
        ))
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "github-output"
            summary = Path(directory) / "summary"
            env = {
                **self.credentials,
                "GITHUB_OUTPUT": str(output),
                "GITHUB_STEP_SUMMARY": str(summary),
            }
            stdout = io.StringIO()
            with patch.dict(os.environ, env, clear=True), \
                    patch.object(cd_probe, "probe", return_value=False), \
                    contextlib.redirect_stdout(stdout):
                result = cd_probe.main()

            self.assertEqual(result, 0)
            self.assertIn("ready=false", output.read_text(encoding="utf-8"))
            self.assertIn("SKIPPED", summary.read_text(encoding="utf-8"))
            self.assertIn("pending", summary.read_text(encoding="utf-8").lower())
            self.assertIn("::notice::", stdout.getvalue())
            combined = stdout.getvalue() + output.read_text() + summary.read_text()
            for secret in secret_values:
                self.assertNotIn(secret, combined)

    def test_ready_cli_output_on_success(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "github-output"
            summary = Path(directory) / "summary"
            env = {
                **self.credentials,
                "GITHUB_OUTPUT": str(output),
                "GITHUB_STEP_SUMMARY": str(summary),
            }
            with patch.dict(os.environ, env, clear=True), \
                    patch.object(cd_probe, "probe", return_value=True):
                result = cd_probe.main()
            self.assertEqual(result, 0)
            self.assertIn("ready=true", output.read_text(encoding="utf-8"))


class CliStdinCredentialTests(unittest.TestCase):
    def test_dev_stdin_credentials_are_read_from_stdin_without_opening_path(self):
        cli_path = ROOT / "scripts/sumak/cli.py"
        spec = importlib.util.spec_from_file_location("sumak_cli_stdin_test", cli_path)
        cli = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cli)
        data = "\n".join((
            "SUMAK_QA_AWS_ACCOUNT_ID=123456789012",
            "SUMAK_QA_AWS_ACCESS_KEY_ID=ASIA_TEST",
            "SUMAK_QA_AWS_SECRET_ACCESS_KEY=secret",
            "SUMAK_QA_AWS_SESSION_TOKEN=session",
            "",
        ))
        stdin = io.StringIO(data)
        with patch.object(cli.sys, "stdin", stdin), patch("builtins.open", mock_open()) as mocked_open:
            result = cli.load_credentials("/dev/stdin", "qa")
        self.assertEqual(result.account.account_id, "123456789012")
        self.assertEqual(result.account.access_key_id, "ASIA_TEST")
        mocked_open.assert_not_called()


if __name__ == "__main__":
    unittest.main()
