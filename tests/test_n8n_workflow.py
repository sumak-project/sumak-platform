"""Structure and secret checks of the versioned n8n export. Runtime is covered by e2e_local.py."""

import json
import pathlib
import re
import unittest

EXPORT = (
    pathlib.Path(__file__).resolve().parents[1]
    / "integration/n8n/workflows/sumak-notify-telegram.json"
)


class N8nWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.text = EXPORT.read_text(encoding="utf-8")
        self.workflow = json.loads(self.text)
        self.nodes = {node["name"]: node for node in self.workflow["nodes"]}

    def test_only_expected_nodes_so_nothing_calls_back_or_queries_a_database(self):
        types = {node["type"].removeprefix("n8n-nodes-base.") for node in self.nodes.values()}
        self.assertEqual(types, {"webhook", "code", "if", "httpRequest", "respondToWebhook"})
        code = " ".join(n["parameters"].get("jsCode", "") for n in self.nodes.values())
        self.assertEqual(set(re.findall(r"require\('([^']+)'\)", code)), {"crypto", "fs"})
        self.assertNotRegex(code, r"httpRequest|fetch\(")

    def test_webhook_keeps_the_raw_body_on_the_contract_path(self):
        parameters = self.nodes["Signed webhook"]["parameters"]
        self.assertEqual(parameters["path"], "v1/notify-telegram")
        self.assertEqual(parameters["httpMethod"], "POST")
        self.assertTrue(parameters["options"]["rawBody"])

    def test_sender_uses_explicit_timeout_one_try_and_environment_token(self):
        sender = self.nodes["Send Telegram message"]
        self.assertEqual(sender["typeVersion"], 4)
        self.assertEqual(sender["parameters"]["options"]["timeout"], 5000)
        self.assertFalse(sender["retryOnFail"])
        self.assertNotIn("credentials", sender)
        self.assertEqual(
            sender["parameters"]["url"],
            "={{ $env.TELEGRAM_API_BASE_URL }}/bot{{ $env.TELEGRAM_BOT_TOKEN }}/sendMessage",
        )

    def test_executions_are_not_saved(self):
        settings = self.workflow["settings"]
        self.assertEqual(settings["saveDataSuccessExecution"], "none")
        self.assertEqual(settings["saveDataErrorExecution"], "none")
        self.assertFalse(settings["saveManualExecutions"])

    def test_export_holds_no_secret_chat_id_or_pinned_data(self):
        self.assertEqual(self.workflow.get("pinData"), {})
        for pattern in (r"\d{6,}:[A-Za-z0-9_-]{30,}", r"[0-9a-f]{64}", r"-100\d{8,}"):
            self.assertNotRegex(self.text, pattern)

    def test_v1_2_templates_and_recipient_routing(self):
        code = self.nodes["Verify and claim"]["parameters"]["jsCode"]
        for template in ("IDENTITY_LINKED", "ROLE_ASSIGNMENT_CHANGED", "ACCOUNT_SUSPENDED",
                         "PROFILE_COMPLETED", "PROFILE_UPDATED", "CONSENT_CHANGED",
                         "LOGIN_SUCCEEDED", "LOGOUT_SUCCEEDED", "SESSION_REPLACED",
                         "INCIDENT_STATUS_CHANGED",
                         "CONFIG_RULE_PUBLISHED"):
            self.assertIn(template, code)
        self.assertIn("RECIPIENT_CHAT", code)
        self.assertIn("^-?[0-9]{5,20}$", code)
        body = self.nodes["Send Telegram message"]["parameters"]["jsonBody"]
        self.assertIn("chat_id: $json.chatId", body)
        # The chat id never reaches the stored record, only the digest.
        record = self.nodes["Record outcome"]["parameters"]["jsCode"]
        self.assertNotIn("chatId", record)


if __name__ == "__main__":
    unittest.main()
