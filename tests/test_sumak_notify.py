"""Mock-only tests for synthetic n8n notification CLI integration."""
from __future__ import annotations

import hashlib
import hmac
import io
import json
import logging
import sys
import unittest
import uuid
from unittest.mock import Mock
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "scripts/sumak"))

import access  # noqa: E402
import environments  # noqa: E402
import notify  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
AWS_ENV = {"AWS_CONFIG_FILE": "/tmp/synthetic-aws-config"}
HOSTS = ["203.0.113.11"]
WEBHOOK_CREDENTIAL = "synthetic-credential"
HMAC_KEY = "synthetic-hmac-key"


class NotifyTests(unittest.TestCase):
    def runner(self, fail_at=None, hosts=HOSTS):
        calls = []

        def run(argv, env):
            calls.append((argv, env))
            joined = " ".join(argv)
            if fail_at and fail_at in joined:
                return access.Result(1, "", "must not leak")
            if "describe-instances" in joined:
                return access.Result(0, json.dumps(hosts), "")
            if "webhook-credential" in joined:
                value = WEBHOOK_CREDENTIAL
            elif "webhook-hmac-key" in joined:
                value = HMAC_KEY
            else:
                raise AssertionError(joined)
            return access.Result(0, json.dumps(value), "")

        return run, calls

    def test_send_posts_signed_synthetic_completion_and_parses_receipt(self):
        runner, calls = self.runner()
        posted = []

        def post(url, body, headers):
            posted.append((url, body, headers))
            payload = json.loads(body)
            return {"deliveryId": payload["deliveryId"], "duplicate": False, "outcome": "SENT"}

        result = notify.send(QA, AWS_ENV, runner=runner, post=post)
        self.assertIsNone(result)
        self.assertEqual(len(calls), 3)
        self.assertTrue(all(call_env is AWS_ENV for _, call_env in calls))
        url, body, headers = posted[0]
        payload = json.loads(body)
        self.assertEqual(url, "https://203.0.113.11.sslip.io/hooks/v1/notify-telegram")
        self.assertEqual(payload["destinationRef"], "SPRINT1_TEST_CHAT")
        self.assertEqual(payload["templateCode"], "UP_COMPLETED")
        self.assertEqual(set(payload["variables"]), {"occurredAt"})
        self.assertEqual(headers["X-Sumak-Credential"], WEBHOOK_CREDENTIAL)
        expected = "v1=" + hmac.new(HMAC_KEY.encode(), body, hashlib.sha256).hexdigest()
        self.assertEqual(headers["X-Sumak-Signature"], expected)
        self.assertEqual(headers["X-Correlation-Id"], payload["deliveryId"])
        uuid.UUID(payload["deliveryId"])
        self.assertIn("webhook-credential", " ".join(calls[1][0]))
        self.assertIn("webhook-hmac-key", " ".join(calls[2][0]))

    def test_bad_host_cardinality_does_not_post(self):
        for hosts in ([], HOSTS + ["203.0.113.12"]):
            runner, _ = self.runner(hosts=hosts)
            post = Mock()
            with self.subTest(hosts=hosts), self.assertRaisesRegex(
                RuntimeError, "notification unconfirmed"
            ):
                notify.send(QA, AWS_ENV, runner=runner, post=post)
            post.assert_not_called()

    def test_aws_and_http_failures_are_sanitized(self):
        failed_runner, _ = self.runner(fail_at="webhook-credential")
        failed_post = Mock()
        with self.assertRaisesRegex(RuntimeError, "notification unconfirmed") as raised:
            notify.send(QA, AWS_ENV, runner=failed_runner, post=failed_post)
        failed_post.assert_not_called()
        self.assertNotIn("must not leak", str(raised.exception))

        successful_runner, _ = self.runner()
        post = Mock(side_effect=RuntimeError("secret=synthetic-credential"))
        with self.assertLogs(access.LOG, level=logging.INFO) as captured:
            with self.assertRaisesRegex(RuntimeError, "notification unconfirmed") as raised:
                notify.send(QA, AWS_ENV, runner=successful_runner, post=post)
        post.assert_called_once()
        self.assertNotIn("synthetic-credential", str(raised.exception))
        self.assertNotIn("synthetic-credential", "\n".join(captured.output))

    def test_actual_workflow_accepts_sprint_one_template_without_recipient_chat(self):
        workflow_path = ROOT / "integration/n8n/workflows/sumak-notify-telegram.json"
        workflow = json.loads(workflow_path.read_text(encoding="utf-8"))
        code = next(node["parameters"]["jsCode"] for node in workflow["nodes"]
                    if node["name"] == "Verify and claim")
        marker = "UP_COMPLETED"
        self.assertIn(marker, code)
        self.assertRegex(code, r"UP_COMPLETED[\s\S]{0,500}SPRINT1_TEST_CHAT")
        self.assertRegex(code, r"UP_COMPLETED[\s\S]{0,500}occurredAt")
        self.assertNotRegex(code, r"UP_COMPLETED[\s\S]{0,500}RECIPIENT_CHAT")

    def test_secrets_are_absent_from_sanitized_error(self):
        runner, _ = self.runner()

        def leaking_runner(argv, env):
            if "webhook-credential" in " ".join(argv):
                raise RuntimeError("synthetic-credential synthetic-hmac-key")
            return runner(argv, env)

        with self.assertLogs(access.LOG, level=logging.INFO) as captured:
            with self.assertRaises(RuntimeError) as raised:
                notify.send(QA, AWS_ENV, runner=leaking_runner, post=lambda *_: None)
        self.assertNotIn(WEBHOOK_CREDENTIAL, str(raised.exception))
        self.assertNotIn(HMAC_KEY, str(raised.exception))
        self.assertNotIn(WEBHOOK_CREDENTIAL, "\n".join(captured.output))
        self.assertNotIn(HMAC_KEY, "\n".join(captured.output))

    def test_duplicate_or_non_sent_receipt_is_not_claimed_as_success(self):
        runner, _ = self.runner()
        with self.assertRaisesRegex(RuntimeError, "notification unconfirmed"):
            notify.send(QA, AWS_ENV, runner=runner,
                        post=lambda *_: {"deliveryId": "id", "duplicate": True, "outcome": "FAILED"})

    def test_waits_for_the_host_and_sends_once(self):
        runner, _ = self.runner()
        answers, probed, waits = [False, False, True], [], []
        post = Mock(side_effect=lambda url, body, headers: {"deliveryId": json.loads(body)["deliveryId"], "outcome": "SENT"})

        def probe(host):
            probed.append(host)
            return answers.pop(0)

        notify.send(QA, AWS_ENV, runner=runner, post=post, probe=probe, sleep=waits.append, clock=lambda: 0.0)
        self.assertEqual(probed, ["203.0.113.11.sslip.io"] * 3)
        self.assertEqual(len(waits), 2)
        post.assert_called_once()

    def test_host_that_never_answers_sends_nothing_and_says_how_to_retry(self):
        runner, _ = self.runner()
        post = Mock()
        ticks = iter(range(0, 10000, 500))
        with self.assertRaisesRegex(RuntimeError, "nothing was sent.*--only notify"):
            notify.send(QA, AWS_ENV, runner=runner, post=post, probe=lambda host: False, sleep=lambda s: None,
                        clock=lambda: float(next(ticks)))
        post.assert_not_called()

    def test_unsupported_environment_fails_without_aws_or_post(self):
        runner, calls = self.runner()
        with self.assertRaisesRegex(RuntimeError, "unsupported"):
            notify.send(environments.ENVIRONMENTS["dev"], AWS_ENV,
                        runner=runner, post=lambda *_: self.fail("posted"))
        self.assertEqual(calls, [])

if __name__ == "__main__":
    unittest.main()
