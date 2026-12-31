"""Wiring checks for engagement-svc in the local compose stack, smoke and CI routing (SCRUM-440). No Docker daemon needed."""
import re
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / "infra/local"
COMPOSE = (LOCAL / "compose.yaml").read_text()
ENV_EXAMPLE = (LOCAL / ".env.example").read_text()
SMOKE = (LOCAL / "smoke.sh").read_text()


def service(name):
    match = re.search(rf"^  {name}:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S)
    assert match is not None, name
    return match.group(1)


class EngagementLocalWiringTest(unittest.TestCase):
    def test_service_env_is_injected_and_ports_are_loopback(self):
        block = service("engagement-svc")
        for expected in (
            "OTEL_SERVICE_NAME: engagement-svc",
            "ENGAGEMENT_DB_URL: jdbc:postgresql://postgres:5432/sumak_engagement",
            "ENGAGEMENT_DB_USERNAME: engagement_runtime",
            "ENGAGEMENT_DB_PASSWORD: ${ENGAGEMENT_RUNTIME_PASSWORD:?}",
            "ENGAGEMENT_GRPC_SERVICE_TOKEN: ${ENGAGEMENT_GRPC_SERVICE_TOKEN:?}",
            "engagement-migration: {condition: service_completed_successfully}",
            "otel-collector: {condition: service_started}",
            "healthcheck: *app-health",
            '"127.0.0.1:${ENGAGEMENT_HTTP_PORT:-18116}:8080"',
            '"127.0.0.1:${ENGAGEMENT_GRPC_HOST_PORT:-19116}:9090"',
        ):
            self.assertIn(expected, block)
        self.assertNotRegex(block, r"(?im)^\s+\w*password:\s*[^$\s]")

    def test_host_ports_do_not_collide_with_other_services(self):
        ports = re.findall(r'"127\.0\.0\.1:\$\{(\w+):-(\d+)\}:', COMPOSE)
        seen = {}
        for name, port in ports:
            self.assertNotIn(port, seen, f"{name} collides with {seen.get(port)}")
            seen[port] = name

    def test_migration_database_bootstrap_and_opt_in_seed(self):
        mig = service("engagement-migration")
        self.assertIn("image: sumak-engagement-svc:local", mig)
        self.assertIn("ENGAGEMENT_DB_MIGRATION_USERNAME: engagement_migration", mig)
        self.assertIn("ENGAGEMENT_DB_MIGRATION_PASSWORD: ${ENGAGEMENT_MIGRATION_PASSWORD:?}", mig)
        self.assertIn("ENGAGEMENT_FLYWAY_LOCATIONS: ${ENGAGEMENT_FLYWAY_LOCATIONS:-classpath:db/migration}", mig)
        init = (LOCAL / "postgres/init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_engagement engagement", init)
        init_block = service("business-db-init")
        self.assertIn("ENGAGEMENT_RUNTIME_PASSWORD", init_block)
        self.assertIn("ENGAGEMENT_MIGRATION_PASSWORD", init_block)

    def test_bff_admin_reaches_engagement_with_the_service_token(self):
        block = service("bff-admin")
        self.assertIn("BFF_ADMIN_ENGAGEMENT_GRPC_TARGET: engagement-svc:9090", block)
        self.assertIn("BFF_ADMIN_ENGAGEMENT_GRPC_SERVICE_TOKEN: ${ENGAGEMENT_GRPC_SERVICE_TOKEN:?}", block)
        self.assertIn("engagement-svc: {condition: service_healthy}", block)

    def test_env_example_has_local_only_values_and_the_seed_location(self):
        for name in ("ENGAGEMENT_MIGRATION_PASSWORD", "ENGAGEMENT_RUNTIME_PASSWORD", "ENGAGEMENT_GRPC_SERVICE_TOKEN"):
            self.assertRegex(ENV_EXAMPLE, rf"(?m)^{name}=local-")
        self.assertRegex(ENV_EXAMPLE, r"(?m)^ENGAGEMENT_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed$")

    def test_smoke_checks_engagement(self):
        for expected in ("engagement-svc /health/ready 200", "engagement migrations applied", "engagement_runtime"):
            self.assertIn(expected, SMOKE)

    def test_contracts_route_the_service_and_the_bff(self):
        from scripts.ci import detect_changes
        with patch.object(detect_changes, "ROUTING_CONFIG", ROOT / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", ROOT):
            result = detect_changes.route(["contracts/protobuf/engagement/v1/engagement_service.proto"])
            tasks = result["gradle_tasks"].split()
            self.assertIn(":services:engagement-svc:check", tasks)
            self.assertIn(":platform:bff-admin:check", tasks)
            self.assertEqual(result["blocked"], "false")
            result = detect_changes.route(["contracts/graphql/engagement-v1.graphqls"])
            self.assertIn(":platform:bff-admin:check", result["gradle_tasks"].split())
            self.assertEqual(result["blocked"], "false")


if __name__ == "__main__":
    unittest.main()
