"""Contract and wiring checks for media-svc (SCRUM-374): asyncapi facts, local compose, QA config and deploy."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASYNCAPI = ROOT / "contracts/events/media-v1.asyncapi.yaml"
COMPOSE = (ROOT / "infra/local/compose.yaml").read_text()
ENV_EXAMPLE = (ROOT / "infra/local/.env.example").read_text()
EVENTS = {
    "MediaUploadConfirmed": "sumak.media.media-upload-confirmed.v1",
    "MediaUploaded": "sumak.media.media-uploaded.v1",
    "MediaRejected": "sumak.media.media-rejected.v1",
    "MediaExpired": "sumak.media.media-expired.v1",
}


def service(name):
    match = re.search(rf"^  {name}:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S)
    assert match is not None, name
    return match.group(1)


def schema(source, name):
    block = source.split("  schemas:", 1)[1]
    match = re.search(rf"^    {name}:\n((?:      .*\n)+)", block, re.M)
    assert match is not None, name
    return match.group(1)


class MediaAsyncApiTest(unittest.TestCase):
    def setUp(self):
        self.assertTrue(ASYNCAPI.is_file(), "contracts/events/media-v1.asyncapi.yaml is missing")
        self.source = ASYNCAPI.read_text(encoding="utf-8")

    def test_four_channels_with_kebab_topics_and_send_operations(self):
        self.assertTrue(self.source.startswith("asyncapi: 3.0.0"))
        for event, topic in EVENTS.items():
            self.assertIn(f"address: {topic}", self.source)
            self.assertIn(f"$ref: '#/components/messages/{event}'", self.source)
            self.assertIn(f"publish{event}:", self.source)
        self.assertEqual(self.source.count("action: send"), 4)

    def test_payload_fields_match_what_the_outbox_publishes(self):
        envelope = {"eventId", "occurredAt", "aggregateId", "aggregateVersion"}
        base = {"mediaRef", "resourceKind", "version"}
        expected = {
            "MediaUploadConfirmed": base | {"state"},
            "MediaUploaded": base | {"status"},
            "MediaRejected": base | {"state", "reasonCode"},
            "MediaExpired": base | {"state"},
        }
        for event, fields in expected.items():
            text = schema(self.source, event)
            required = set(re.search(r"required: \[([^\]]*)\]", text).group(1).split(", "))
            self.assertEqual(required, fields, event)
            for field in fields:
                self.assertRegex(text, rf"(?m)^\s+{field}:", f"{event}.{field}")
        self.assertEqual(set(re.search(r"required: \[([^\]]*)\]", schema(self.source, "EventEnvelope")).group(1).split(", ")), envelope)

    def test_no_private_data_in_the_facts(self):
        self.assertNotRegex(self.source, r"(?i)\burl\b|objectKey|\bchecksum:|latitude|longitude|capturedAt|email")

    def test_routing_lists_the_media_service(self):
        routing = (ROOT / "config/ci/path-routing.json").read_text()
        self.assertRegex(routing, r'"contracts/events/media-v1\.asyncapi\.yaml":\s*\[\s*":services:media-svc"')


class MediaLocalComposeTest(unittest.TestCase):
    def test_media_svc_env_is_injected_with_safe_defaults(self):
        block = service("media-svc")
        for line in (
            "OTEL_SERVICE_NAME: media-svc",
            "MEDIA_DB_URL: jdbc:postgresql://postgres:5432/sumak_media",
            "MEDIA_DB_USERNAME: media_runtime",
            "MEDIA_DB_PASSWORD: ${MEDIA_RUNTIME_PASSWORD:?}",
            "MEDIA_IDENTITY_GRPC_TARGET: identity-svc:9090",
            "MEDIA_IDENTITY_GRPC_ALLOW_PLAINTEXT: \"true\"",
            "MEDIA_KAFKA_BOOTSTRAP_SERVERS: kafka:9092",
            "MEDIA_OUTBOX_RELAY_ENABLED: \"true\"",
            "MEDIA_EXPIRY_ENABLED: ${MEDIA_EXPIRY_ENABLED:-false}",
            "MEDIA_EXPIRY_GRACE: ${MEDIA_EXPIRY_GRACE:-PT1H}",
            "MEDIA_EXPIRY_DELAY: ${MEDIA_EXPIRY_DELAY:-PT5M}",
            "MEDIA_EXPIRY_BATCH_SIZE: ${MEDIA_EXPIRY_BATCH_SIZE:-50}",
            "MEDIA_S3_BUCKETS: PRIVATE=${MEDIA_S3_BUCKET:-sumak-local-media}",
            "MEDIA_S3_ENDPOINT: http://localstack:4566",
            "MEDIA_S3_PATH_STYLE: \"true\"",
            "MEDIA_S3_REGION: us-east-1",
            "9090",
            "media-migration: {condition: service_completed_successfully}",
            "media-bucket-init: {condition: service_completed_successfully}",
            "kafka-topics-init: {condition: service_completed_successfully}",
        ):
            self.assertIn(line, block)
        self.assertNotRegex(block, r"(?im)^\s+\w*password:\s*[^$\s]")

    def test_media_migration_and_database_bootstrap(self):
        mig = service("media-migration")
        self.assertIn("MEDIA_DB_MIGRATION_PASSWORD: ${MEDIA_MIGRATION_PASSWORD:?}", mig)
        self.assertIn("business-db-init: {condition: service_completed_successfully}", mig)
        self.assertIn("MEDIA_GRPC_ENABLED: \"false\"", mig)
        init = (ROOT / "infra/local/postgres/init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_media media", init)
        self.assertIn("MEDIA_RUNTIME_PASSWORD", service("business-db-init"))

    def test_localstack_is_pinned_and_creates_the_bucket(self):
        self.assertRegex(service("localstack"), r"image: localstack/localstack:3\.8\.1")
        self.assertIn("127.0.0.1:", service("localstack"))
        self.assertIn("s3api create-bucket", service("media-bucket-init"))
        self.assertIn("MEDIA_RUNTIME_PASSWORD=", ENV_EXAMPLE)
        self.assertIn("MEDIA_MIGRATION_PASSWORD=", ENV_EXAMPLE)
        self.assertNotRegex(ENV_EXAMPLE, r"(?m)^MEDIA_EXPIRY_ENABLED=")

    def test_media_topics_are_precreated(self):
        topics = service("kafka-topics-init")
        for topic in EVENTS.values():
            self.assertIn(topic, topics)


class MediaQaConfigTest(unittest.TestCase):
    def test_values_ecr_and_postgres_owner(self):
        values = (ROOT / "config/qa/media-svc-values.yaml").read_text()
        self.assertIn("fullnameOverride: media-svc", values)
        self.assertIn("existingConfigMap: media-svc-env", values)
        self.assertIn("existingSecret: media-svc-db", values)
        self.assertIn("/sumak/qa/media-svc", values)
        self.assertIn("sha256:" + "0" * 64, values)
        self.assertRegex(values, r"(?s)extraPorts:\s*- name: grpc\s*port: 9090")
        qa = ROOT / "infra/accounts/sumak-qa/us-east-1/qa"
        self.assertIn('repository_name = "sumak/qa/media-svc"', (qa / "ecr/main.tf").read_text())
        self.assertRegex((qa / "postgresql/main.tf").read_text(), r'secret_owners\s*=\s*\[[^\]]*"media"')
        self.assertIn("media-svc-headless", (ROOT / "infra/k8s/qa/grpc-headless.yaml").read_text())


if __name__ == "__main__":
    unittest.main()
