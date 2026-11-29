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
        self.assertEqual(types, {"webhook", "code", "if", "telegram", "respondToWebhook"})
        code = " ".join(n["parameters"].get("jsCode", "") for n in self.nodes.values())
        self.assertEqual(set(re.findall(r"require\('([^']+)'\)", code)), {"crypto", "fs"})
        self.assertNotRegex(code, r"httpRequest|fetch\(")

    def test_webhook_keeps_the_raw_body_on_the_contract_path(self):
        parameters = self.nodes["Signed webhook"]["parameters"]
        self.assertEqual(parameters["path"], "v1/notify-telegram")
        self.assertEqual(parameters["httpMethod"], "POST")
        self.assertTrue(parameters["options"]["rawBody"])

    def test_telegram_uses_a_credential_reference_one_try_and_the_configured_chat(self):
        telegram = self.nodes["Send Telegram message"]
        self.assertEqual(set(telegram["credentials"]["telegramApi"]), {"id", "name"})
        self.assertFalse(telegram["retryOnFail"])
        self.assertEqual(
            telegram["parameters"]["chatId"], "={{ $env.SUMAK_TELEGRAM_TEST_CHAT_ID }}"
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


if __name__ == "__main__":
    unittest.main()
