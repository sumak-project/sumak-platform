"""Temporary n8n Architecture gate over the Sprint 1 reduced notification flow (SCRUM-175).

Static checks, plus the verification node of the export run under Node.js. Each check returns its
violations, so the same function is applied to the repository (none expected) and to a broken copy
(negative evidence). SCRUM-176 replaces the reduced flow and this gate. Scope and limits:
integration/n8n/README.md. Export structure and secrets are also covered by test_n8n_workflow,
proxy routes and image pinning by test_n8n_environments.
"""

import copy
import json
import pathlib
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
N8N = ROOT / "integration/n8n"
EXPORT = N8N / "workflows/sumak-notify-telegram.json"

NODE_TYPES = {
    "n8n-nodes-base.webhook": 1,
    "n8n-nodes-base.code": 2,
    "n8n-nodes-base.if": 1,
    "n8n-nodes-base.httpRequest": 1,
    "n8n-nodes-base.respondToWebhook": 1,
}
TELEGRAM_URL = "={{ $env.TELEGRAM_API_BASE_URL }}/bot{{ $env.TELEGRAM_BOT_TOKEN }}/sendMessage"
SENDER_PARAMETERS = {
    "method", "url", "sendBody", "contentType", "specifyBody", "jsonBody", "options",
}
FORBIDDEN_CODE = {
    "a network call": r"fetch\s*\(|\$http|httpRequest|XMLHttpRequest|WebSocket|://",
    "an unlisted helper": r"helpers\s*\[|helpers\.(?!getBinaryDataBuffer\b)",
    "dynamic code or imports": r"\bimport\b|\beval\b|\bFunction\s*\(|globalThis|process\.",
    "an open loop or timer": r"\bwhile\s*\(|for\s*\(\s*;|setInterval|setTimeout",
}
PREDECESSORS = {
    "Signed webhook": set(),
    "Verify and claim": {("Signed webhook", 0)},
    "Send?": {("Verify and claim", 0)},
    "Send Telegram message": {("Send?", 0)},
    "Record outcome": {("Send Telegram message", 0)},
    "Respond": {("Send?", 1), ("Record outcome", 0)},
}

COMMON_ENVIRONMENT = {
    "SUMAK_ENVIRONMENT", "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL", "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY",
    "SUMAK_TELEGRAM_TEST_CHAT_ID", "TELEGRAM_BOT_TOKEN", "TELEGRAM_API_BASE_URL",
    "N8N_ENDPOINT_WEBHOOK", "N8N_BLOCK_ENV_ACCESS_IN_NODE", "NODE_FUNCTION_ALLOW_BUILTIN",
    "EXECUTIONS_DATA_SAVE_ON_SUCCESS", "EXECUTIONS_DATA_SAVE_ON_ERROR",
    "EXECUTIONS_DATA_SAVE_MANUAL_EXECUTIONS", "EXECUTIONS_DATA_HARD_DELETE_BUFFER",
    "EXECUTIONS_DATA_PRUNE_HARD_DELETE_INTERVAL", "N8N_DIAGNOSTICS_ENABLED",
    "N8N_VERSION_NOTIFICATIONS_ENABLED", "N8N_TEMPLATES_ENABLED",
    "N8N_COMMUNITY_PACKAGES_ENABLED",
}
OWN_DATABASE = {
    "DB_TYPE": "postgresdb",
    "DB_POSTGRESDB_HOST": "postgres",
    "DB_POSTGRESDB_PORT": '"5432"',
    "DB_POSTGRESDB_DATABASE": "sumak_n8n",
    "DB_POSTGRESDB_USER": "sumak_n8n",
}
QA_ENVIRONMENT = {
    "QA_SUMAK_ENVIRONMENT", "QA_SUMAK_NOTIFY_WEBHOOK_CREDENTIAL",
    "QA_SUMAK_NOTIFY_WEBHOOK_HMAC_KEY", "QA_SUMAK_TELEGRAM_TEST_CHAT_ID", "QA_TELEGRAM_BOT_TOKEN",
}
DEPLOYED_ENVIRONMENT = (
    (COMMON_ENVIRONMENT - {"TELEGRAM_BOT_TOKEN", "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL",
                           "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY"}) | set(OWN_DATABASE) | QA_ENVIRONMENT
    | {"DB_POSTGRESDB_PASSWORD", "N8N_ENCRYPTION_KEY", "N8N_HOST", "N8N_PROTOCOL", "WEBHOOK_URL"}
    # "Connect with Telegram" (SCRUM-305): the URL has no literal value; it is injected per environment.
    | {"SUMAK_TELEGRAM_POLLING", "SUMAK_TELEGRAM_LINK_URL"}
)
SECRET_NAME = re.compile(r"(CREDENTIAL|HMAC_KEY|BOT_TOKEN|CHAT_ID|PASSWORD|ENCRYPTION_KEY)$")

SECRET_REFERENCE = r"\$\{[A-Z0-9_]+(:\?[^}]*|:-)\}"

CONFIG = "services/config-svc/src/main/"
GATEWAY = "platform/api-gateway/src/main/"
CONFIG_JAVA = CONFIG + "java/ec/gob/sumak/config/"
SERVICE = CONFIG_JAVA + "application/NotificationWebhookService.java"
SCHEDULE = CONFIG_JAVA + "adapter/out/NotificationWebhookConfiguration.java"
CONFIG_SENDER = CONFIG_JAVA + "adapter/out/SignedWebhookGateway.java"
GATEWAY_PACKAGE = GATEWAY + "java/ec/gob/sumak/gateway/notification/"
GATEWAY_SENDER = GATEWAY_PACKAGE + "LoginNotifier.java"
WEBHOOK_REFERENCE = re.compile(
    r"SUMAK_NOTIFY_|X-Sumak-(Credential|Signature)|notify-telegram\"|/hooks/v1/"
    r"|sumak\.(?!contracts\b)[a-z]+\.[a-z.-]*notif"
)
WEBHOOK_OWNERS = (
    CONFIG_JAVA + "adapter/out/",
    CONFIG + "resources/application.yml",
    GATEWAY_PACKAGE,
    GATEWAY + "resources/application.yaml",
    # notification-svc (SCRUM-204): its outbound adapter and settings are the only places that know the webhook.
    "services/notification-svc/src/main/java/ec/gob/sumak/notification/adapter/out/",
    # "Connect with Telegram": the signed inbound completion called by n8n (same scheme, other direction).
    "services/notification-svc/src/main/java/ec/gob/sumak/notification/adapter/in/http/",
    "services/notification-svc/src/main/resources/application.yml",
)


def workflow_violations(workflow):
    """(a) only sends notifications; (c) one bounded send; (d) nothing stored in the export."""
    found = []
    nodes = workflow["nodes"]
    types = [node["type"] for node in nodes]
    for node_type in set(types) | set(NODE_TYPES):
        if types.count(node_type) != NODE_TYPES.get(node_type, 0):
            found.append(f"node type not allowed or wrong count: {node_type}")
    for node in nodes:
        name, parameters = node["name"], node.get("parameters", {})
        if "credentials" in node:
            found.append(f"{name}: node credentials are not allowed")
        if node.get("retryOnFail") or "maxTries" in node:
            found.append(f"{name}: node retry is not allowed")
        if node["type"].endswith(".code"):
            code = parameters.get("jsCode", "")
            if set(parameters) != {"jsCode"}:
                found.append(f"{name}: only JavaScript code is allowed")
            for module in re.findall(r"\brequire\b\s*(\([^)]*\))?", code):
                if module not in ("('crypto')", "('fs')"):
                    found.append(f"{name}: module not allowed: require{module}")
            for reason, pattern in FORBIDDEN_CODE.items():
                if re.search(pattern, code):
                    found.append(f"{name}: code contains {reason}")
        if node["type"].endswith(".httpRequest"):
            if parameters.get("url") != TELEGRAM_URL or parameters.get("method") != "POST":
                found.append(f"{name}: only a POST to Telegram sendMessage is allowed")
            if set(parameters) - SENDER_PARAMETERS:
                found.append(f"{name}: unlisted request parameter")
            options = parameters.get("options", {})
            if set(options) != {"timeout"} or not 0 < options["timeout"] <= 10000:
                found.append(f"{name}: needs only a timeout of at most 10 s")
    predecessors = {node["name"]: set() for node in nodes}
    for source, outputs in workflow["connections"].items():
        if set(outputs) != {"main"}:
            found.append(f"{source}: unlisted connection type")
        for index, targets in enumerate(outputs.get("main", [])):
            for target in targets:
                predecessors.setdefault(target["node"], set()).add((source, index))
    # An exact acyclic graph: one way to the send, only after verification, and no loop.
    if predecessors != PREDECESSORS:
        found.append("connections differ from the verified acyclic graph")
    if workflow.get("pinData") or workflow.get("staticData"):
        found.append("pinned or static data in the export")
    settings = workflow.get("settings", {})
    for key, value in (
        ("saveDataSuccessExecution", "none"),
        ("saveDataErrorExecution", "none"),
        ("saveManualExecutions", False),
        ("saveExecutionProgress", False),
    ):
        if settings.get(key) != value:
            found.append(f"execution data may be saved: {key}")
    return found


def start_script_violations(script):
    found = []
    for credential in re.findall(r'\btype:\s*"([^"]+)"', script):
        if credential != "telegramApi":
            found.append(f"credential type not allowed: {credential}")
    allowed = {'"$source_export"', "/tmp/sumak-notify-telegram-qa.json",
               "/opt/sumak/workflows/sumak-notify-telegram.json",
               "/opt/sumak/workflows/sumak-telegram-link.json"}
    for source in re.findall(r"import:workflow\s+--input=(\S+)", script):
        if source not in allowed:
            found.append(f"unlisted workflow import: {source}")
    for assigned in re.findall(r"(?m)^source_export=(\S+)", script):
        if assigned != "/opt/sumak/workflows/sumak-notify-telegram.json":
            found.append(f"unlisted workflow source: {assigned}")
    return found


def compose_services(text):
    """Services of these compose files: {name: {key: [stripped entry lines]}}."""
    services, section, service, key = {}, None, None, None
    for line in text.splitlines():
        entry = line.strip()
        if not entry or entry.startswith("#"):
            continue
        indent = len(line) - len(line.lstrip())
        if indent == 0:
            section = entry.split(":")[0]
        elif section == "services" and indent == 2:
            service = services.setdefault(entry.rstrip(":"), {})
        elif section == "services" and indent == 4:
            key, _, value = entry.partition(":")
            service[key] = [value.strip()] if value.strip() else []
        elif section == "services":
            service[key].append(entry)
    return services


def environment_of(service):
    return dict(
        (name, value.strip())
        for name, _, value in (line.partition(":") for line in service.get("environment", []))
    )


def ports_of(service):
    return [line.removeprefix("- ").strip('"') for line in service.get("ports", [])]


def compose_violations(text, deployed):
    """(a)/(e) own storage and no route to SUMAK; (d) no literal secret or saved execution."""
    found = []
    for key in ("env_file", "network_mode", "networks", "extra_hosts", "external", "links",
                "privileged", "volumes_from", "extends", "<<"):
        if re.search(rf"(?m)^\s*(- )?{re.escape(key)}\s*:", text):
            found.append(f"compose key not allowed: {key}")
    services = compose_services(text)
    expected = {"n8n", "postgres", "nginx"} if deployed else {"n8n"}
    if set(services) != expected:
        return found + [f"unexpected services: {sorted(services)}"]
    environment = environment_of(services["n8n"])
    all_environment = {
        name: value for item in services.values()
        for name, value in environment_of(item).items()
    }
    allowed = DEPLOYED_ENVIRONMENT if deployed else COMMON_ENVIRONMENT
    found += [f"n8n setting not allowed: {name}" for name in sorted(set(environment) - allowed)]
    if deployed:
        for name, value in OWN_DATABASE.items():
            if environment.get(name) != value:
                found.append(f"n8n must use its own database: {name}")
    telegram = "https://api.telegram.org"
    if not deployed:
        telegram = "${TELEGRAM_API_BASE_URL:-" + telegram + "}"
    if environment.get("TELEGRAM_API_BASE_URL") != telegram:
        found.append("the outbound base address must be Telegram")
    for name in (("TELEGRAM_BOT_TOKEN", "QA_TELEGRAM_BOT_TOKEN",
                 "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL", "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY",
                 "QA_SUMAK_NOTIFY_WEBHOOK_CREDENTIAL", "QA_SUMAK_NOTIFY_WEBHOOK_HMAC_KEY")
                 if deployed else ()):
        if name in all_environment:
            found.append(f"raw bot/webhook environment is not allowed: {name}")
    for name, value in environment.items():
        own_url = name == "WEBHOOK_URL" and value == "https://${N8N_PUBLIC_HOST}/"
        if "://" in value and name != "TELEGRAM_API_BASE_URL" and not own_url:
            found.append(f"unlisted address in n8n setting: {name}")
    for name, expected_value in (
        ("EXECUTIONS_DATA_SAVE_ON_SUCCESS", "none"),
        ("EXECUTIONS_DATA_SAVE_ON_ERROR", "none"),
        ("EXECUTIONS_DATA_SAVE_MANUAL_EXECUTIONS", '"false"'),
    ):
        if environment.get(name) != expected_value:
            found.append(f"execution data may be saved: {name}")
    for service_name, service in services.items():
        for name, value in environment_of(service).items():
            if SECRET_NAME.search(name) and not re.fullmatch(SECRET_REFERENCE, value):
                found.append(f"secret must come from the environment: {name}")
        for volume in service.get("volumes", []):
            source = volume.removeprefix("- ").split(":")[0]
            if volume == "- /run/sumak-n8n/notify:/run/notify:ro":
                if not deployed or service_name != "n8n":
                    found.append("notification tmpfs is allowed only on deployed n8n")
                continue
            if "/run/sumak-n8n/notify" in volume or "/run/notify" in volume:
                found.append("notification mount must be the exact read-only tmpfs")
                continue
            own = re.fullmatch(
                r"[a-z0-9-]+|\./[A-Za-z0-9./_-]+|\.\./workflows"
                r"|\./\$\{N8N_NGINX_SITE",  # the mode switch; the part after ":" is the default
                source,
            )
            if not own or "docker.sock" in volume:
                found.append(f"volume not allowed: {source}")
    ports = ports_of(services["n8n"])
    if deployed:
        if ports != ["127.0.0.1:5678:5678"]:
            found.append("the n8n port must be published on loopback only")
        if ports_of(services["postgres"]):
            found.append("the n8n database must not publish a port")
        if ports_of(services["nginx"]) != ["80:8080", "443:8443"]:
            found.append("the proxy publishes only 80 and 443")
    elif ports != ["127.0.0.1:${N8N_PORT:-5679}:5678"]:
        found.append("the n8n port must be published on loopback only")
    return found


def exposure_violations(proxy, terraform):
    found = []
    if re.findall(r"proxy_pass\s+(\S+);", proxy) != ["$n8n"] or re.findall(
        r"set\s+\$n8n\s+(\S+);", proxy
    ) != ["http://n8n:5678"]:
        found.append("the proxy must forward only to n8n through the filtered location")
    ingress = re.findall(r"ingress\s*\{(.*?)\n  \}", terraform, re.DOTALL)
    ports = [re.findall(r"(?:from|to)_port\s*=\s*(\d+)", block) for block in ingress]
    if ports != [["80", "80"], ["443", "443"]] or "aws_vpc_security_group_ingress_rule" in terraform:
        found.append("the host security group admits only 80 and 443")
    return found


def without_comments(java):
    return re.sub(r"(?s:/\*.*?\*/)|(?m:^[ \t]*//[^\n]*)", "", java)


def java_sources():
    sources = {}
    for pattern in ("services/*/src/main", "platform/*/src/main"):
        for directory in ROOT.glob(pattern):
            for path in directory.rglob("*"):
                if path.suffix in (".java", ".yml", ".yaml", ".properties"):
                    sources[path.relative_to(ROOT).as_posix()] = path.read_text(encoding="utf-8")
    return sources


def isolation_violations(sources):
    """(b) only the adapter and the notifier know the webhook, and neither blocks a caller."""
    found = []
    code = {
        path: without_comments(text) if path.endswith(".java") else text
        for path, text in sources.items()
    }
    for path, text in code.items():
        if WEBHOOK_REFERENCE.search(text) and not path.startswith(WEBHOOK_OWNERS):
            found.append(f"webhook referenced outside its adapter: {path}")
        if "sumak_n8n" in text:
            found.append(f"service refers to the n8n database: {path}")
        if re.search(r"\bNotificationWebhookService\b|\bdeliverNext\b", text) and path not in (
            SERVICE, SCHEDULE,
        ):
            found.append(f"delivery reachable outside its schedule: {path}")
        if re.search(r"\bLoginNotifier\b", text) and not path.startswith(GATEWAY_PACKAGE):
            found.append(f"login notifier used outside its package: {path}")
    if not re.search(r"class SignedWebhookGateway implements NotificationGateway\b",
                     code.get(CONFIG_SENDER, "")):
        found.append("the config-svc sender must implement the NotificationGateway port")
    schedule = code.get(SCHEDULE, "")
    if not all(part in schedule for part in (
        "newSingleThreadScheduledExecutor", "scheduleWithFixedDelay(this::run",
    )):
        found.append("config-svc delivery must run on its own scheduled thread")
    notifier = code.get(GATEWAY_SENDER, "")
    if ".sendAsync(" not in notifier or re.search(
        r"\.send\(|\.join\(|\.block\w*\(|Thread\.sleep|\.get\([^)]+\)",
        notifier,
    ):
        found.append("the login notifier must send asynchronously and never wait")
    return found


def sender_violations(sources):
    """(c) both senders sign, authenticate and are bounded in time and attempts."""
    found = []
    for path in (CONFIG_SENDER, GATEWAY_SENDER):
        text = without_comments(sources.get(path, ""))
        for required in (
            '.header("X-Sumak-Credential", credential)',
            '.header("X-Sumak-Signature", sign(body))',
            ".connectTimeout(CONNECT_TIMEOUT)",
            ".followRedirects(HttpClient.Redirect.NEVER)",
            '"https".equalsIgnoreCase(target.getScheme())',
        ):
            if required not in text:
                found.append(f"{path}: missing {required}")
        if not re.search(r"\.timeout\((RESPONSE_TIMEOUT|responseTimeout)\)", text):
            found.append(f"{path}: missing request timeout")
        for name in ("CONNECT_TIMEOUT", "RESPONSE_TIMEOUT"):
            seconds = re.search(rf"\b{name} = Duration\.ofSeconds\((\d+)\)", text)
            if not seconds or not 0 < int(seconds[1]) <= 10:
                found.append(f"{path}: {name} must be at most 10 s")
        if re.search(r"\bwhile\s*\(|\bfor\s*\(|\.retry\w*\(", text):
            found.append(f"{path}: a sender makes one attempt")
    service = without_comments(sources.get(SERVICE, ""))
    attempts = re.search(r"\bMAX_ATTEMPTS = (\d+);", service)
    loops = re.findall(r"\b(?:for|while)\s*\(([^{]*)\)\s*\{", service)
    if (
        not attempts
        or int(attempts[1]) > 3
        or loops != ["int attempt = 0; attempt < MAX_ATTEMPTS; attempt++"]
        or "MAX_AGE = Duration.ofMinutes(5)" not in service
        or "isAfter(notification.occurredAt().plus(MAX_AGE))" not in service
    ):
        found.append("config-svc retries must stay within 3 attempts and 5 minutes")
    return found


# Runs the verification node with synthetic requests; prints one "send:status" per case.
HARNESS = r"""
const crypto = require('crypto');
const code = require('fs').readFileSync(process.argv[1], 'utf8');
const run = Object.getPrototypeOf(async () => {}).constructor('require', '$env', '$input', code);
const settings = {
  SUMAK_NOTIFY_WEBHOOK_CREDENTIAL: 'synthetic-credential',
  SUMAK_NOTIFY_WEBHOOK_HMAC_KEY: 'synthetic-key',
  SUMAK_TELEGRAM_TEST_CHAT_ID: 'synthetic-chat',
  SUMAK_NOTIFY_STATE_DIR: process.argv[2],
};
const call = async (change = {}) => {
  const body = {
    deliveryId: crypto.randomUUID(), destinationRef: 'SPRINT1_TEST_CHAT',
    templateCode: 'LOGIN_SUCCEEDED', variables: { occurredAt: new Date().toISOString() },
    sentAt: new Date(Date.now() - (change.age || 0)).toISOString(),
    nonce: change.nonce || crypto.randomBytes(16).toString('hex'),
  };
  const raw = Buffer.from(JSON.stringify(body));
  const headers = {
    'x-sumak-credential': change.credential ?? 'synthetic-credential',
    'x-sumak-signature': change.signature ?? 'v1=' + crypto
      .createHmac('sha256', change.key || 'synthetic-key').update(raw).digest('hex'),
  };
  const input = { first: () => ({ json: { headers }, binary: { data: {} } }) };
  const helpers = { getBinaryDataBuffer: async () => change.tamper
    ? Buffer.concat([raw, Buffer.from(' ')]) : raw };
  const [item] = await run.call({ helpers }, require, change.env || settings, input);
  return `${item.json.send}:${item.json.status || ''}`;
};
(async () => {
  const nonce = 'a'.repeat(32);
  const results = {
    valid: await call({ nonce }),
    replayed: await call({ nonce }),
    unsigned: await call({ signature: '' }),
    wrongKey: await call({ key: 'other' }),
    tampered: await call({ tamper: true }),
    wrongCredential: await call({ credential: 'other' }),
    stale: await call({ age: 600000 }),
    noSecrets: await call({ env: { SUMAK_NOTIFY_STATE_DIR: process.argv[2] } }),
  };
  console.log(JSON.stringify(results));
})();
"""


def authentication_violations(workflow):
    """(c) behaviour of the verification node: only an authentic, fresh request may send."""
    node = shutil.which("node")
    if not node:
        raise AssertionError("node is required: the gate must not be skipped")
    code = next(n for n in workflow["nodes"] if n["name"] == "Verify and claim")
    with tempfile.TemporaryDirectory() as directory:
        source = pathlib.Path(directory) / "verify.js"
        source.write_text(code["parameters"]["jsCode"], encoding="utf-8")
        output = subprocess.run(
            [node, "-e", HARNESS, str(source), directory],
            check=True, capture_output=True, text=True, timeout=60,
        ).stdout
    results = json.loads(output)
    found = [] if results.pop("valid") == "true:" else ["an authentic request is not accepted"]
    found += [
        f"request not rejected: {case}" for case, result in results.items() if result != "false:401"
    ]
    return found


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


class RepositoryTest(unittest.TestCase):
    """The repository passes the gate."""

    def test_export_only_sends_notifications_with_one_bounded_attempt(self):
        # The second export is the "Connect with Telegram" poller, gated by tests/test_n8n_telegram_link.py.
        self.assertEqual(
            sorted(N8N.glob("workflows/**/*.json")),
            sorted([EXPORT, N8N / "workflows/sumak-telegram-link.json"]),
        )
        self.assertEqual(workflow_violations(json.loads(EXPORT.read_text(encoding="utf-8"))), [])

    def test_start_scripts_import_only_the_export_and_a_telegram_credential(self):
        for path in ("integration/n8n/start.sh", "integration/n8n/deploy/start.sh"):
            self.assertEqual(start_script_violations(read(path)), [], path)

    def test_webhook_rejects_unauthentic_requests(self):
        workflow = json.loads(EXPORT.read_text(encoding="utf-8"))
        self.assertEqual(authentication_violations(workflow), [])

    def test_deployed_compose_has_own_storage_and_a_loopback_editor(self):
        text = read("integration/n8n/deploy/docker-compose.yml")
        self.assertEqual(compose_violations(text, deployed=True), [])

    def test_local_compose_has_own_storage_and_a_loopback_editor(self):
        text = read("integration/n8n/docker-compose.yml")
        self.assertEqual(compose_violations(text, deployed=False), [])

    def test_example_settings_hold_no_secret(self):
        for line in read("integration/n8n/.env.example").splitlines():
            name, _, value = line.partition("=")
            if SECRET_NAME.search(name):
                self.assertEqual(value, "", name)

    def test_proxy_and_security_group_do_not_expose_the_editor(self):
        self.assertEqual(
            exposure_violations(
                read("integration/n8n/deploy/default.conf.template"),
                read("infra/modules/n8n-host/main.tf"),
            ),
            [],
        )

    def test_services_use_n8n_only_through_isolated_non_blocking_components(self):
        self.assertEqual(isolation_violations(java_sources()), [])

    def test_senders_are_signed_and_bounded(self):
        self.assertEqual(sender_violations(java_sources()), [])

    def test_pull_request_ci_always_runs_this_module(self):
        workflow = read(".github/workflows/pr-validation.yml")
        trigger = workflow[: workflow.index("\njobs:")]
        self.assertNotIn("paths", trigger)
        step = re.search(
            r"- name: Test quality gate policy\n(.*?)(?=\n      - name:)", workflow, re.DOTALL
        )[1]
        self.assertEqual(step.strip(), "run: python3 -m unittest discover -s tests -v")


class NegativeEvidenceTest(unittest.TestCase):
    """Every check reports a violation introduced in a copy of the repository content."""

    def setUp(self):
        self.workflow = json.loads(EXPORT.read_text(encoding="utf-8"))
        self.deployed = read("integration/n8n/deploy/docker-compose.yml")
        self.local = read("integration/n8n/docker-compose.yml")
        self.sources = java_sources()

    def assert_found(self, violations, expected):
        self.assertTrue(any(expected in item for item in violations), f"{expected}: {violations}")

    def changed(self, node, change):
        workflow = copy.deepcopy(self.workflow)
        change(next(item for item in workflow["nodes"] if item["name"] == node))
        return workflow

    def replaced(self, text, old, new):
        self.assertIn(old, text)
        return text.replace(old, new, 1)

    def test_workflow_violations(self):
        for node_type in ("n8n-nodes-base.postgres", "n8n-nodes-base.httpRequest"):
            workflow = copy.deepcopy(self.workflow)
            workflow["nodes"].append({"name": "Extra", "type": node_type, "parameters": {}})
            self.assert_found(workflow_violations(workflow), f"wrong count: {node_type}")
        sender = "Send Telegram message"
        cases = (
            (sender, lambda n: n.update(credentials={"postgres": {}}), "node credentials"),
            (sender, lambda n: n.update(retryOnFail=True), "node retry"),
            (sender, lambda n: n["parameters"].update(url="http://config-svc/x"), "only a POST"),
            (sender, lambda n: n["parameters"]["options"].pop("timeout"), "timeout"),
            (sender, lambda n: n["parameters"]["options"].update(proxy="x"), "timeout"),
            (sender, lambda n: n["parameters"].update(authentication="x"), "unlisted request"),
        )
        for code, expected in (
            ("require('pg')", "module not allowed"),
            ('require("child_process")', "module not allowed"),
            ("await fetch (u)", "network call"),
            ("this.helpers.request(u)", "unlisted helper"),
            ("await import('pg')", "dynamic code"),
            ("while (true) {}", "open loop"),
        ):
            cases += ((
                "Record outcome",
                lambda n, code=code: n["parameters"].update(jsCode=code),
                expected,
            ),)
        for node, change, expected in cases:
            with self.subTest(expected=expected):
                self.assert_found(workflow_violations(self.changed(node, change)), expected)

    def test_graph_data_and_settings_violations(self):
        for source, target in (("Record outcome", "Verify and claim"),
                               ("Signed webhook", "Send Telegram message")):
            workflow = copy.deepcopy(self.workflow)
            workflow["connections"][source]["main"][0].append(
                {"node": target, "type": "main", "index": 0}
            )
            self.assert_found(workflow_violations(workflow), "connections differ")
        for key, value, expected in (
            ("pinData", {"Signed webhook": []}, "pinned or static"),
            ("staticData", {"token": "x"}, "pinned or static"),
            ("settings", {}, "execution data"),
        ):
            self.assert_found(workflow_violations({**self.workflow, key: value}), expected)

    def test_start_script_violations(self):
        self.assert_found(start_script_violations('type: "postgres",'), "credential type")
        self.assert_found(
            start_script_violations("n8n import:workflow --input=/tmp/other.json"), "unlisted"
        )

    def test_authentication_violations(self):
        for old, new, case in (
            ("if (!same(String(headers['x-sumak-signature']", "if (false && !same(String(''",
             "unsigned"),
            ("if (!same(String(headers['x-sumak-credential']", "if (false && !same(String(''",
             "wrongCredential"),
            ("> 300000", "> 3000000", "stale"),
            ("${request.nonce}`, '', { flag: 'wx' }", "${request.nonce}`, '', { flag: 'w' }",
             "replayed"),
        ):
            workflow = self.changed(
                "Verify and claim",
                lambda n: n["parameters"].update(
                    jsCode=self.replaced(n["parameters"]["jsCode"], old, new)
                ),
            )
            with self.subTest(case=case):
                self.assert_found(authentication_violations(workflow), case)

    def test_compose_violations(self):
        for old, new, expected in (
            ('"127.0.0.1:5678:5678"', '"5678:5678"', "loopback"),
            ("DB_POSTGRESDB_HOST: postgres", "DB_POSTGRESDB_HOST: db.internal", "own database"),
            ("DB_TYPE: postgresdb", "DB_TYPE: postgresdb\n      IDENTITY_HOST: identity-svc",
             "setting not allowed"),
            ("https://api.telegram.org", "https://example.invalid", "must be Telegram"),
            ("N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}",
             "N8N_HOST: http://config-svc", "unlisted address"),
            ("ON_ERROR: none", "ON_ERROR: all", "execution data"),
            ("N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}",
             "N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}\n      SUMAK_NOTIFY_WEBHOOK_CREDENTIAL: literal",
             "raw bot/webhook"),
            ("N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}",
             "N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}\n      TELEGRAM_BOT_TOKEN: ${TELEGRAM_BOT_TOKEN:?missing Parameter Store value}",
             "raw bot/webhook"),
            ("    volumes:\n      - n8n-data:/home/node/.n8n",
             "    volumes:\n      - /run/sumak-n8n/other:/run/notify:ro\n      - n8n-data:/home/node/.n8n",
             "exact read-only tmpfs"),
            ("    volumes:\n      - n8n-data:/home/node/.n8n",
             "    volumes:\n      - /run/sumak-n8n/notify:/run/notify\n      - n8n-data:/home/node/.n8n",
             "exact read-only tmpfs"),
            ("N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}",
             "N8N_HOST: ${N8N_PUBLIC_HOST:?missing public hostname}\n      TELEGRAM_BOT_TOKEN: ${TELEGRAM_BOT_TOKEN:?missing Parameter Store value}",
             "raw bot/webhook"),
            ("    volumes:\n      - n8n-data:/home/node/.n8n",
             "    volumes:\n      - /run/sumak-n8n/other:/run/notify:ro\n      - n8n-data:/home/node/.n8n",
             "exact read-only tmpfs"),
            ("- n8n-data:/home/node/.n8n", "- /var/run/docker.sock:/var/run/docker.sock",
             "volume not allowed"),
            ("    volumes:\n      - postgres-data",
             '    ports:\n      - "5432:5432"\n    volumes:\n      - postgres-data',
             "must not publish"),
            ('"443:8443"', '"443:8443"\n      - "5678:5678"', "only 80 and 443"),
            ("    depends_on:", "    network_mode: host\n    depends_on:", "network_mode"),
        ):
            with self.subTest(expected=expected):
                text = self.replaced(self.deployed, old, new)
                self.assert_found(compose_violations(text, deployed=True), expected)
        text = self.replaced(self.local, '"127.0.0.1:', '"0.0.0.0:')
        self.assert_found(compose_violations(text, deployed=False), "loopback")

    def test_exposure_violations(self):
        proxy = read("integration/n8n/deploy/default.conf.template")
        terraform = read("infra/modules/n8n-host/main.tf")
        self.assert_found(
            exposure_violations(proxy + "\nproxy_pass http://n8n:5678;", terraform), "proxy"
        )
        opened = self.replaced(terraform, "to_port     = 443", "to_port     = 5678")
        self.assert_found(exposure_violations(proxy, opened), "security group")

    def test_isolation_violations(self):
        for path, text, expected in (
            (CONFIG_JAVA + "domain/Leak.java", 'String u = "SUMAK_NOTIFY_WEBHOOK_URL";',
             "outside its adapter"),
            ("services/identity-svc/src/main/java/Leak.java", 'h("X-Sumak-Signature");',
             "outside its adapter"),
            (CONFIG_JAVA + "adapter/in/Leak.java", "service.deliverNext();", "its schedule"),
            ("platform/api-gateway/src/main/java/Leak.java", "LoginNotifier n;", "its package"),
            ("services/config-svc/src/main/resources/x.yml", "db: sumak_n8n", "n8n database"),
        ):
            with self.subTest(expected=expected):
                self.assert_found(isolation_violations({**self.sources, path: text}), expected)
        for path, old, new, expected in (
            (CONFIG_SENDER, "implements NotificationGateway,", "implements", "port"),
            (SCHEDULE, "newSingleThreadScheduledExecutor", "newScheduler", "scheduled thread"),
            (GATEWAY_SENDER, ".sendAsync(", ".send(", "never wait"),
            (GATEWAY_SENDER, "} catch (RuntimeException", "pending.join(); } catch (RuntimeException",
             "never wait"),
        ):
            with self.subTest(expected=expected):
                changed = self.replaced(self.sources[path], old, new)
                self.assert_found(isolation_violations({**self.sources, path: changed}), expected)

    def test_sender_violations(self):
        for path, old, new, expected in (
            (CONFIG_SENDER, '"X-Sumak-Signature"', '"X-Other"', "missing"),
            (GATEWAY_SENDER, ".timeout(RESPONSE_TIMEOUT)", "", "missing request timeout"),
            (GATEWAY_SENDER, "Duration.ofSeconds(10)", "Duration.ofSeconds(600)", "at most 10 s"),
            (GATEWAY_SENDER, "    try {", "    while (true) {}\n    try {", "one attempt"),
            (SERVICE, "MAX_ATTEMPTS = 3", "MAX_ATTEMPTS = 300", "retries"),
            (SERVICE, "attempt < MAX_ATTEMPTS", "true", "retries"),
        ):
            with self.subTest(expected=expected):
                changed = self.replaced(self.sources[path], old, new)
                self.assert_found(sender_violations({**self.sources, path: changed}), expected)


if __name__ == "__main__":
    unittest.main()
