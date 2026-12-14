"""The synthetic n8n sender signs the exact body it posts and only reports confirmed deliveries."""

import contextlib
import hashlib
import hmac
import io
import json
import sys
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "integration/n8n/scripts"))
import send_test  # noqa: E402

DELIVERY = str(uuid.UUID(int=7))
SIGNING_VALUE = "synthetic-signing-value"
SETTINGS = {
    "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL": "synthetic-credential",
    "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY": SIGNING_VALUE,
    "N8N_PORT": "5999",
}


class Connection:
    status = 200
    receipt = {"deliveryId": DELIVERY, "outcome": "SENT", "duplicate": True}
    failure = None
    sent = None
    closed = False

    def __init__(self, host, port, timeout):
        Connection.target = (host, port, timeout)

    def request(self, method, path, body, headers):
        if self.failure:
            raise self.failure
        Connection.sent = (method, path, body, headers)

    def getresponse(self):
        response = io.BytesIO(json.dumps(self.receipt).encode())
        response.status = self.status
        return response

    def close(self):
        Connection.closed = True


class SendTest(unittest.TestCase):
    def run_main(self, *arguments, settings=SETTINGS, **connection):
        stand_in = type("Stub", (Connection,), connection)
        output, errors = io.StringIO(), io.StringIO()
        with (
            patch.dict("os.environ", settings, clear=True),
            patch.object(sys, "argv", ["send_test", *arguments]),
            patch("http.client.HTTPConnection", stand_in),
            contextlib.redirect_stdout(output),
            contextlib.redirect_stderr(errors),
        ):
            code = send_test.main()
        return code, output.getvalue(), errors.getvalue()

    def test_confirmed_delivery_is_signed_and_reported(self):
        code, output, _ = self.run_main("--delivery-id", DELIVERY, "--version", "3")
        self.assertEqual(0, code)
        method, path, body, headers = Connection.sent
        self.assertEqual(("POST", "/hooks/v1/notify-telegram"), (method, path))
        expected = hmac.new(SIGNING_VALUE.encode(), body, hashlib.sha256).hexdigest()
        self.assertEqual(f"v1={expected}", headers["X-Sumak-Signature"])
        self.assertEqual(3, json.loads(body)["variables"]["ruleVersion"])
        self.assertEqual(("127.0.0.1", 5999, 10), Connection.target)
        line = json.loads(output)
        self.assertEqual(("SENT", "INFO", True), (line["message"], line["level"], line["duplicate"]))
        self.assertNotIn(SIGNING_VALUE, output)
        self.assertTrue(Connection.closed)

    def test_rejected_mismatched_or_unreachable_is_unconfirmed(self):
        cases = (
            {"status": 401},
            {"receipt": {"deliveryId": "other", "outcome": "SENT"}},
            {"receipt": ["not", "an", "object"]},
            {"failure": OSError("refused")},
        )
        for case in cases:
            with self.subTest(case):
                code, output, _ = self.run_main("--delivery-id", DELIVERY, **case)
                self.assertEqual(1, code)
                line = json.loads(output)
                self.assertEqual(("ERROR", "Unconfirmed"), (line["level"], line["message"]))

    def test_missing_settings_send_nothing(self):
        Connection.sent = None
        code, _, errors = self.run_main(settings={})
        self.assertEqual(2, code)
        self.assertIn("Inject synthetic webhook settings", errors)
        self.assertIsNone(Connection.sent)


if __name__ == "__main__":
    unittest.main()
