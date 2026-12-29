"""Wiring checks for registry-svc in the local compose stack and smoke (SCRUM-396). No Docker daemon needed."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / "infra/local"
COMPOSE = (LOCAL / "compose.yaml").read_text()
ENV_EXAMPLE = (LOCAL / ".env.example").read_text()
SMOKE = (LOCAL / "smoke.sh").read_text()


def service(name):
    match = re.search(rf"^  {name}:\n(.*?)(?=^  \S|\Z)", COMPOSE, re.M | re.S)
    assert match is not None, name
    return match.group(1)


class RegistryLocalWiringTest(unittest.TestCase):
    def test_registry_svc_env_is_injected_and_pepper_comes_from_localstack(self):
        block = service("registry-svc")
        for expected in (
            "OTEL_SERVICE_NAME: registry-svc",
            "REGISTRY_DB_URL: jdbc:postgresql://postgres:5432/sumak_registry",
            "REGISTRY_DB_USERNAME: registry_runtime",
            "REGISTRY_DB_PASSWORD: ${REGISTRY_RUNTIME_PASSWORD:?}",
            "REGISTRY_GRPC_SERVICE_TOKEN: ${REGISTRY_GRPC_SERVICE_TOKEN:?}",
            "REGISTRY_IMPORT_SERVICE_TOKEN: ${REGISTRY_IMPORT_SERVICE_TOKEN:?}",
            "REGISTRY_PEPPER_SECRET_ID: ${REGISTRY_PEPPER_SECRET_ID:-sumak/local/registry/pepper}",
            "REGISTRY_PEPPER_ENDPOINT: http://localstack:4566",
            "REGISTRY_PEPPER_REGION: us-east-1",
            "registry-migration: {condition: service_completed_successfully}",
            "registry-pepper-init: {condition: service_completed_successfully}",
            "otel-collector: {condition: service_started}",
            "healthcheck: *app-health",
            '"127.0.0.1:${REGISTRY_HTTP_PORT:-18112}:8080"',
            '"127.0.0.1:${REGISTRY_GRPC_HOST_PORT:-19112}:9090"',
        ):
            self.assertIn(expected, block)
        self.assertNotRegex(block, r"(?im)^\s+\w*password:\s*[^$\s]")

    def test_registry_migration_and_database_bootstrap(self):
        mig = service("registry-migration")
        self.assertIn("REGISTRY_DB_MIGRATION_PASSWORD: ${REGISTRY_MIGRATION_PASSWORD:?}", mig)
        self.assertIn("business-db-init: {condition: service_completed_successfully}", mig)
        self.assertIn('REGISTRY_GRPC_ENABLED: "false"', mig)
        init = (LOCAL / "postgres/init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_registry registry", init)
        self.assertIn("REGISTRY_RUNTIME_PASSWORD", service("business-db-init"))
        self.assertIn("REGISTRY_MIGRATION_PASSWORD", service("business-db-init"))

    def test_localstack_serves_secrets_manager_and_a_throwaway_pepper_is_created(self):
        self.assertRegex(service("localstack"), r"SERVICES: s3,secretsmanager")
        init = service("registry-pepper-init")
        self.assertIn("aws secretsmanager create-secret", init)
        self.assertIn("describe-secret", init)  # idempotent
        self.assertIn("localstack: {condition: service_healthy}", init)
        self.assertIn("synthetic", init)  # never a real secret

    def test_env_example_has_local_only_values(self):
        for name in ("REGISTRY_MIGRATION_PASSWORD", "REGISTRY_RUNTIME_PASSWORD",
                     "REGISTRY_GRPC_SERVICE_TOKEN", "REGISTRY_IMPORT_SERVICE_TOKEN"):
            self.assertRegex(ENV_EXAMPLE, rf"(?m)^{name}=local-")
        self.assertNotRegex(ENV_EXAMPLE, r"(?m)^REGISTRY_PEPPER_SECRET_ID=")

    def test_smoke_checks_registry(self):
        for expected in ("registry-svc /health/ready 200", "registry migrations applied",
                         "registry_runtime", "RegistryEligibility/CheckEligibility", "DENY",
                         "Unauthenticated"):
            self.assertIn(expected, SMOKE)

    def test_readme_documents_registry(self):
        readme = (LOCAL / "README.md").read_text()
        for expected in ("registry-svc", "sumak_registry", "18112", "19112"):
            self.assertIn(expected, readme)


if __name__ == "__main__":
    unittest.main()
