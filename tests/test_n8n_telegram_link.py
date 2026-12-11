"""Gate of the "Connect with Telegram" n8n workflow: it only polls getUpdates, signs the completion
request to notification-svc and replies through the same Telegram sendMessage API. Static checks plus
the planning node run under Node.js with synthetic updates. Runtime: infra/local/smoke.sh."""

import json
import pathlib
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
EXPORT = ROOT / "integration/n8n/workflows/sumak-telegram-link.json"
TELEGRAM = "={{ $env.TELEGRAM_API_BASE_URL }}/bot{{ $env.TELEGRAM_BOT_TOKEN }}"
ALLOWED_TYPES = {
    "n8n-nodes-base.scheduleTrigger", "n8n-nodes-base.code", "n8n-nodes-base.httpRequest",
    "n8n-nodes-base.if",
}
HARNESS = r"""
const crypto = require('crypto');
const code = require('fs').readFileSync(process.argv[2], 'utf8');
const run = Object.getPrototypeOf(async () => {}).constructor('require', '$env', '$input', '$getWorkflowStaticData', code);
const env = { SUMAK_TELEGRAM_LINK_CREDENTIAL: 'synthetic-credential', SUMAK_TELEGRAM_LINK_HMAC_KEY: 'synthetic-key' };
const TOKEN = 'abcdefghijklmnopqrstuvwxyz012345';
const update = (id, text, type = 'private') => ({ update_id: id, message: { text, chat: { id: 424242424, type } } });
(async () => {
  const data = {};
  const call = async (updates, settings = env) => run(require, settings, { first: () => ({ json: { ok: true, result: updates } }) }, () => data);
  const linked = await call([update(10, `/start ${TOKEN}`), update(11, '/start'), update(12, 'hola'),
    update(13, `/start ${TOKEN}`, 'group'), update(14, '/start short'), update(15, '/start ' + 'A'.repeat(65))]);
  const body = JSON.stringify({ token: TOKEN, chatId: '424242424' });
  const signature = 'v1=' + crypto.createHmac('sha256', 'synthetic-key').update(body).digest('hex');
  const failClosed = await call([update(20, `/start ${TOKEN}`)], { ...env, SUMAK_TELEGRAM_LINK_HMAC_KEY: 'synthetic-credential' });
  console.log(JSON.stringify({
    actions: linked.map((i) => i.json.action), offset: data.offset,
    body: linked[0].json.body === body, signature: linked[0].json.signature === signature,
    chat: linked[1].json.chatId, failClosed: failClosed.length,
  }));
})();
"""


def load():
    return json.loads(EXPORT.read_text(encoding="utf-8"))


class LinkWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.workflow = load()
        self.nodes = {node["name"]: node for node in self.workflow["nodes"]}

    def test_only_expected_node_types_and_no_credentials_or_retries(self):
        self.assertLessEqual({n["type"] for n in self.nodes.values()}, ALLOWED_TYPES)
        for name, node in self.nodes.items():
            self.assertNotIn("credentials", node, name)
            if node["type"].endswith("httpRequest"):
                self.assertFalse(node["retryOnFail"], name)
                self.assertLessEqual(node["parameters"]["options"]["timeout"], 10000, name)

    def test_telegram_calls_use_the_environment_token_and_only_three_methods(self):
        urls = {n["parameters"]["url"] for n in self.nodes.values() if n["type"].endswith("httpRequest")}
        self.assertEqual(urls, {TELEGRAM + "/getUpdates", TELEGRAM + "/sendMessage",
                                "={{ $env.SUMAK_TELEGRAM_LINK_URL }}"})

    def test_completion_is_signed_raw_json_to_the_configured_endpoint(self):
        parameters = self.nodes["Complete link"]["parameters"]
        headers = {h["name"]: h["value"] for h in parameters["headerParameters"]["parameters"]}
        self.assertEqual(set(headers), {"X-Sumak-Credential", "X-Sumak-Signature"})
        self.assertEqual(parameters["contentType"], "raw")
        self.assertEqual(parameters["body"], "={{ $json.body }}")

    def test_code_nodes_use_only_crypto_and_no_network_or_dynamic_code(self):
        code = " ".join(n["parameters"].get("jsCode", "") for n in self.nodes.values())
        self.assertEqual(set(re.findall(r"require\('([^']+)'\)", code)), {"crypto"})
        self.assertNotRegex(code, r"fetch\s*\(|\$http|httpRequest|://|\beval\b|\bFunction\s*\(|process\.")

    def test_acyclic_graph_replies_only_after_planning_and_never_loops(self):
        edges = {(s, t["node"]) for s, o in self.workflow["connections"].items()
                 for ts in o["main"] for t in ts}
        self.assertEqual(edges, {
            ("Every 5 seconds", "Next offset"), ("Next offset", "Get updates"),
            ("Get updates", "Plan updates"), ("Plan updates", "Link?"),
            ("Link?", "Complete link"), ("Link?", "Send reply"),
            ("Complete link", "Linked?"), ("Linked?", "Send reply"),
        })

    def test_executions_are_not_saved_and_no_secret_is_embedded(self):
        settings = self.workflow["settings"]
        self.assertEqual(settings["saveDataSuccessExecution"], "none")
        self.assertEqual(settings["saveDataErrorExecution"], "none")
        self.assertFalse(settings["saveManualExecutions"])
        self.assertFalse(self.workflow["pinData"])
        text = EXPORT.read_text(encoding="utf-8")
        for pattern in (r"\d{6,}:[A-Za-z0-9_-]{30,}", r"[0-9a-f]{64}", r"-100\d{8,}"):
            self.assertNotRegex(text, pattern)

    def test_invalid_link_reply_is_the_documented_text(self):
        self.assertIn("El enlace no es válido o expiró", self.nodes["Plan updates"]["parameters"]["jsCode"])


@unittest.skipUnless(shutil.which("node"), "node is required")
class PlanNodeTest(unittest.TestCase):
    def test_plans_signs_and_advances_the_offset(self):
        code = load()["nodes"][3]["parameters"]["jsCode"]
        with tempfile.TemporaryDirectory() as directory:
            source = pathlib.Path(directory) / "plan.js"
            source.write_text(code, encoding="utf-8")
            harness = pathlib.Path(directory) / "harness.js"
            harness.write_text(HARNESS, encoding="utf-8")
            result = subprocess.run(["node", str(harness), str(source)], check=True,
                                    capture_output=True, text=True).stdout
        out = json.loads(result)
        self.assertEqual(out["actions"], ["LINK", "HELP"])  # others are ignored
        self.assertEqual(out["offset"], 16)
        self.assertTrue(out["body"] and out["signature"])
        self.assertEqual(out["chat"], "424242424")
        self.assertEqual(out["failClosed"], 0)


if __name__ == "__main__":
    unittest.main()
