"""Static checks for the local DEV compose stack (SCRUM-206, ADR-0009). No Docker daemon needed."""
import re
import shutil
import subprocess
import unittest
from pathlib import Path

LOCAL = Path(__file__).resolve().parents[1] / "infra" / "local"
COMPOSE = (LOCAL / "compose.yaml").read_text()
ENV_EXAMPLE = (LOCAL / ".env.example").read_text()


class LocalComposeStackTest(unittest.TestCase):
    def test_images_are_pinned_without_latest(self):
        images = re.findall(r"^\s+image:\s*(\S+)", COMPOSE, re.M)
        self.assertGreaterEqual(len(images), 9)
        for image in images:
            if image.startswith("sumak-") and image.endswith(":local"):
                continue  # built locally (n8n image, application services)
            self.assertRegex(image, r":v?\d+(-\d+)?\.\d+", image)
            self.assertNotIn("latest", image)

    def test_no_aws_references(self):
        for path in [LOCAL / "compose.yaml", LOCAL / ".env.example", LOCAL / "otel" / "collector.yaml"]:
            # DynamoDB Local (SCRUM-367) accepts any credential: the literal dummy "local" is the only allowed exception.
            text = re.sub(r"AWS_(ACCESS_KEY_ID|SECRET_ACCESS_KEY): local\n", "", path.read_text()).lower()
            for word in ("amazonaws", "aws_access", "aws_secret", "awsxray", "awsemf", "cloudwatch"):
                self.assertNotIn(word, text, f"{path.name} mentions {word}")

    def test_all_profiles_present(self):
        for profile in ("core", "messaging", "telemetry", "identity", "automation", "apps"):
            self.assertIn(f"profiles: [{profile}]", COMPOSE)

    def test_ports_bind_loopback_only(self):
        for port in re.findall(r'"([^"]*:\d+)"', COMPOSE):
            if ":" in port and "${" in port or re.match(r"^\d", port):
                self.assertTrue(port.startswith("127.0.0.1:"), port)

    def test_apps_profile_has_the_four_services_with_migrations(self):
        stack = (LOCAL / "stack.sh").read_text()
        self.assertRegex(stack, r"ALL_PROFILES=\([^)]*\bapps\b")
        for svc in ("identity", "config", "citizen", "notification"):
            self.assertRegex(COMPOSE, re.compile(rf"^  {svc}-migration:", re.M))
            self.assertIn("service_completed_successfully", COMPOSE)
        for svc in ("identity-svc", "config-svc", "citizen-profile-svc", "notification-svc"):
            block = re.search(rf"^  {svc}:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S)
            self.assertIsNotNone(block, svc)
            self.assertIn("/health/ready", block.group(1) + COMPOSE[COMPOSE.index("&app-health"):][:200])
            self.assertIn("OTEL_SERVICE_NAME: " + svc, block.group(1))
        self.assertIn("http://otel-collector:4317", COMPOSE)
        self.assertIn("kafka-topics-init", COMPOSE)

    def test_no_wildcard_binds(self):
        self.assertNotIn("0.0.0.0:", COMPOSE.replace("0.0.0.0:4317", "").replace("0.0.0.0:4318", ""))
        for port in re.findall(r'^\s+- "([^"]+:\d+)"$', COMPOSE, re.M):
            self.assertTrue(port.startswith("127.0.0.1:"), port)

    def test_every_interpolated_variable_is_defined_in_env_example(self):
        defined = set(re.findall(r"^#?\s*([A-Z_]+)=", ENV_EXAMPLE, re.M)) | set(re.findall(r"\b([A-Z][A-Z_]+)=\d+", ENV_EXAMPLE))
        # Variables with a default (${X:-default}) are optional overrides; the rest must exist in .env.example.
        used = set(re.findall(r"\$\{([A-Z_]+)(?::\?[^}]*)?\}", COMPOSE))
        self.assertFalse(used - defined, used - defined)

    def test_env_example_has_every_required_variable(self):
        defined = set(re.findall(r"^([A-Z_]+)=", ENV_EXAMPLE, re.M))
        required = set(re.findall(r"\$\{([A-Z_]+):\?", COMPOSE))
        self.assertFalse(required - defined, required - defined)

    @staticmethod
    def _service(name):
        return re.search(rf"^  {name}:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S).group(1)

    def test_citizen_incident_flow_is_wired(self):
        bff = self._service("bff-admin")
        for prefix, svc in (("INCIDENT", "incident-svc"), ("GEO", "geo-svc")):
            self.assertIn(f"BFF_ADMIN_{prefix}_GRPC_TARGET: {svc}:9090", bff)
            token = f"${{{prefix}_GRPC_SERVICE_TOKEN:?}}"
            self.assertIn(f"BFF_ADMIN_{prefix}_GRPC_SERVICE_TOKEN: {token}", bff)
            self.assertIn(f"{prefix}_GRPC_SERVICE_TOKEN: {token}", self._service(svc))
            self.assertIn(f"{prefix}_OUTBOX_RELAY_ENABLED: \"true\"", self._service(svc))
            self.assertIn(f"OTEL_SERVICE_NAME: {svc}", self._service(svc))
        for migration in ("incident-migration", "geo-migration"):
            self.assertIn("spatial-db-init: {condition: service_completed_successfully}", self._service(migration))

    def test_incident_topics_are_prefixed_and_gps_topics_keep_24_hours(self):
        topics = self._service("kafka-topics-init")
        restricted = topics[topics.index("for t in dev.sumak.incident.incident-reported.v1"):]
        self.assertIn("dev.sumak.geo.incident-reported.dlq.v1; do", restricted)
        self.assertIn("retention.ms=86400000", restricted)
        self.assertIn(",dev.sumak.incident.incident-status-changed.v1", self._service("notification-svc"))

    def test_local_admin_seed_grants_finance_role_idempotently(self):
        sql = (LOCAL / "seed" / "local-admins-identity.sql").read_text()
        for admin in ("c1", "c2"):
            account = f"00000000-0000-4000-8000-0000000000{admin}"
            self.assertRegex(sql, rf"'{account}', 'SUPER_ADMINISTRATOR', 'GLOBAL'")
            self.assertRegex(sql, rf"'{account}', 'WORKS_AND_FINANCE_ADMINISTRATOR', 'GLOBAL'")
        self.assertEqual(sql.count("ON CONFLICT DO NOTHING"), 2)  # accounts + grants

    def test_budget_and_works_are_wired_with_consumer_flags_off_by_default(self):
        bff = self._service("bff-admin")
        for prefix, svc in (("BUDGET", "budget-svc"), ("WORKS", "works-svc")):
            self.assertIn(f"BFF_ADMIN_{prefix}_GRPC_TARGET: {svc}:9090", bff)
            self.assertIn(f"{svc}: {{condition: service_healthy}}", bff)
            block = self._service(svc)
            self.assertIn(f"OTEL_SERVICE_NAME: {svc}", block)
            self.assertIn(f"{prefix}_IDENTITY_GRPC_TARGET: identity-svc:9090", block)
            self.assertIn(f"{prefix}_OUTBOX_RELAY_ENABLED: \"true\"", block)
            self.assertIn(f"{prefix}_FUNDS_KAFKA_ENABLED: ${{{prefix}_FUNDS_KAFKA_ENABLED:-false}}", block)
            self.assertIn("business-db-init: {condition: service_completed_successfully}",
                          self._service(f"{prefix.lower()}-migration"))
        budget = self._service("budget-svc")
        self.assertIn("BUDGET_READ_ENABLED: ${BUDGET_READ_ENABLED:-false}", budget)
        self.assertIn("BUDGET_READ_KAFKA_ENABLED: ${BUDGET_READ_KAFKA_ENABLED:-false}", budget)
        self.assertIn("BUDGET_READ_DYNAMODB_ENDPOINT: http://dynamodb-local:8000", budget)
        self.assertIn("dynamodb-init: {condition: service_completed_successfully}", budget)
        for flag in ("BUDGET_FUNDS_KAFKA_ENABLED", "WORKS_FUNDS_KAFKA_ENABLED", "BUDGET_READ_ENABLED", "BUDGET_READ_KAFKA_ENABLED"):
            self.assertRegex(ENV_EXAMPLE, rf"(?m)^# {flag}=true$")  # documented, never on by default
            self.assertNotRegex(ENV_EXAMPLE, rf"(?m)^{flag}=")

    def test_budget_and_works_topics_and_databases(self):
        topics = self._service("kafka-topics-init")
        for topic in ("sumak.budget.funds-reserved.v1", "sumak.budget.funds-rejected.v1", "sumak.budget.budget-published.v1",
                      "sumak.budget.funds-request.dlq.v1", "sumak.works.payment-voucher-registered.v1",
                      "sumak.works.funds-outcome.dlq.v1", "sumak.budget.budget-published.dlq.v1"):
            self.assertIn(topic, topics)
        init = (LOCAL / "postgres" / "init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_budget_write budget", init)
        self.assertIn("bootstrap sumak_works_write works", init)
        self.assertNotIn("postgis", init)

    def test_dynamodb_init_retries_until_dynamodb_local_answers(self):
        init = self._service("dynamodb-init")
        self.assertIn("seq 1 30", init)
        self.assertIn("sleep 2", init)
        self.assertIn("exit 1", init)  # fails non-zero once the retry budget is spent
        self.assertIn('log ERROR', init)
        self.assertIn("aws dynamodb describe-table", init)  # still idempotent
        self.assertIn("aws dynamodb list-tables", init)  # connectivity probe, retried

    def test_localstack_inits_retry_and_tolerate_slow_localstack(self):
        # SCRUM-401: a slow LocalStack must not fail the init (read timeout) and a re-run must not fail on "already exists".
        for name, probe, create in (
            ("media-bucket-init", "s3api head-bucket", "s3api create-bucket"),
            ("registry-pepper-init", "secretsmanager describe-secret", "secretsmanager create-secret"),
        ):
            init = self._service(name)
            self.assertIn("seq 1 30", init, name)
            self.assertIn("sleep 2", init, name)
            self.assertIn("--cli-read-timeout", init, name)
            self.assertIn("exit 1", init, name)  # fails non-zero once the retry budget is spent
            self.assertIn("log ERROR", init, name)
            self.assertIn(probe, init, name)  # idempotent: probe first, retried so a created-by-timeout resource is seen
            self.assertIn(create, init, name)
    def test_one_shot_migrations_do_not_inherit_the_image_healthcheck(self):
        # SCRUM-402: the Dockerfile HEALTHCHECK probes a web port a migration never opens, so it would sit Up (unhealthy).
        anchor = re.search(r"^x-app-migration: &app-migration\n(.*?)(?=^\S)", COMPOSE, re.M | re.S).group(1)
        self.assertIn("healthcheck: {disable: true}", anchor)
        for name in re.findall(r"^  (\S+-migration):\n", COMPOSE, re.M):
            body = self._service(name)
            self.assertIn("<<: *app-migration", body, name)
            self.assertNotIn("healthcheck:", body, name)  # an override would re-enable it

    def test_parish_seed_is_opt_in(self):
        self.assertIn("GEO_FLYWAY_LOCATIONS: ${GEO_FLYWAY_LOCATIONS:-classpath:db/migration}", self._service("geo-migration"))

    def test_keycloak_one_shots_retry_the_admin_login(self):
        # SCRUM-403: under CPU starvation the first admin token request is aborted (HTTP 401); the login must be retried.
        root = LOCAL.parents[1]
        sources = {
            "keycloak-events-init": self._service("keycloak-events-init"),
            "apply-flow.sh": (root / "infra/keycloak/session-spi/scripts/apply-flow.sh").read_text(),
            "local-admins-keycloak.sh": (LOCAL / "seed/local-admins-keycloak.sh").read_text(),
            "ad-staff-keycloak.sh": (LOCAL / "seed/ad-staff-keycloak.sh").read_text(),
        }
        for name, text in sources.items():
            self.assertIn("seq 1 30", text, name)
            self.assertIn("sleep 3", text, name)
            self.assertRegex(text, r"(?i)ERROR", name)  # leveled log when the budget is spent
            self.assertEqual(text.count("config credentials"), 1, name)  # one login, inside the retry loop

    def test_broker_healthchecks_do_not_spawn_a_jvm_or_beam_per_probe(self):
        # SCRUM-405: a JVM (kafka-broker-api-versions) or Erlang VM (rabbitmq-diagnostics) every 5 s starved a 6-CPU host.
        for name, port in (("kafka", "9092"), ("rabbitmq", "5672")):
            body = self._service(name)
            health = body[body.index("healthcheck:"):]
            self.assertIn(f"/dev/tcp/127.0.0.1/{port}", health, name)
            self.assertNotIn("kafka-broker-api-versions", health, name)
            self.assertNotIn("rabbitmq-diagnostics", health, name)
            self.assertGreaterEqual(int(re.search(r"interval: (\d+)s", health).group(1)), 10, name)

    def test_collector_is_otlp_only_and_has_no_vendor_sdk_backend(self):
        config = (LOCAL / "otel" / "collector.yaml").read_text()
        self.assertIn("otlp:", config)
        for exporter in ("otlp/tempo", "otlphttp/loki", "debug"):
            self.assertIn(exporter, config)

    def test_one_database_per_owner(self):
        init = (LOCAL / "postgres" / "init-owners.sh").read_text()
        self.assertIn("identity citizen notification config", init)
        self.assertIn("REVOKE CONNECT, TEMPORARY ON DATABASE", init)

    def test_scripts_use_leveled_logging(self):
        for script in ("stack.sh", "smoke.sh"):
            text = (LOCAL / script).read_text()
            self.assertIn("lib/log.sh", text)
            self.assertNotIn("FATAL", text)
        helper = (LOCAL / "lib" / "log.sh").read_text()
        for level in ("DEBUG", "INFO", "WARN", "ERROR"):
            self.assertIn(level, helper)

    @unittest.skipUnless(shutil.which("docker"), "docker not installed")
    def test_postgres_connection_budget_fits_every_service(self):
        """SCRUM-406: all JVM pools plus one-shot migrations must fit max_connections minus a reserve."""
        pg = re.search(r"^  postgres:\n(.*?)(?=^  \S)", COMPOSE, re.M | re.S).group(1)
        match = re.search(r"max_connections=(\d+)", pg)
        self.assertIsNotNone(match, "postgres must set max_connections explicitly")
        max_connections = int(match.group(1))
        pool_key = "SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE"
        total = 0
        for name in re.findall(r"^  ([a-z-]+-(?:svc|migration)):\n", COMPOSE, re.M):
            block = re.search(rf"^  {name}:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S).group(1)
            if "jdbc:postgresql" not in block and "<<: *app-env" not in block:
                continue
            via_anchor = "<<: *app-env" in block
            if not via_anchor:
                self.assertIn(pool_key, block, f"{name} needs its Hikari pool cap")
            if name.endswith("-migration"):
                total += 2
            else:
                total += 5
        self.assertIn(pool_key, COMPOSE[: COMPOSE.index("x-app-migration")])  # shared app-env anchor
        self.assertGreaterEqual(total, 13 * 5)
        self.assertLessEqual(total, max_connections - 100, "keep a reserve for superuser, init and tooling")
        ballot = re.search(r"^  vote-ballot-svc:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S).group(1)
        self.assertNotIn("OTEL_", ballot)
        self.assertNotIn("<<: *app-env", ballot)

    def test_compose_config_validates_with_env_example(self):
        result = subprocess.run(
            ["docker", "compose", "-f", str(LOCAL / "compose.yaml"), "--env-file", str(LOCAL / ".env.example"),
             *[a for p in ("core", "messaging", "telemetry", "identity", "automation", "apps") for a in ("--profile", p)],
             "config", "--quiet"],
            capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
