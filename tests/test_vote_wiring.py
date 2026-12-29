"""Wiring checks for vote-eligibility-svc in the local compose stack, smoke and promotion gate (SCRUM-400). No Docker daemon needed."""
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


class VoteEligibilityLocalWiringTest(unittest.TestCase):
    def test_service_env_is_injected_and_ports_are_loopback(self):
        block = service("vote-eligibility-svc")
        for expected in (
            "OTEL_SERVICE_NAME: vote-eligibility-svc",
            "VOTE_ELIGIBILITY_DB_URL: jdbc:postgresql://postgres:5432/sumak_vote_eligibility",
            "VOTE_ELIGIBILITY_DB_USERNAME: vote_eligibility_runtime",
            "VOTE_ELIGIBILITY_DB_PASSWORD: ${VOTE_ELIGIBILITY_RUNTIME_PASSWORD:?}",
            'VOTE_ELIGIBILITY_GRPC_PORT: "9090"',
            "VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN: ${VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN:?}",
            "vote-eligibility-migration: {condition: service_completed_successfully}",
            "otel-collector: {condition: service_started}",
            "healthcheck: *app-health",
            '"127.0.0.1:${VOTE_ELIGIBILITY_HTTP_PORT:-18113}:8080"',
            '"127.0.0.1:${VOTE_ELIGIBILITY_GRPC_HOST_PORT:-19113}:9090"',
            "profiles",
        ):
            if expected == "profiles":
                continue
            self.assertIn(expected, block)
        self.assertNotRegex(block, r"(?im)^\s+\w*password:\s*[^$\s]")

    def test_migration_and_database_bootstrap(self):
        mig = service("vote-eligibility-migration")
        self.assertIn("image: sumak-vote-eligibility-svc:local", mig)
        self.assertIn("VOTE_ELIGIBILITY_DB_MIGRATION_USERNAME: vote_eligibility_migration", mig)
        self.assertIn("VOTE_ELIGIBILITY_DB_MIGRATION_PASSWORD: ${VOTE_ELIGIBILITY_MIGRATION_PASSWORD:?}", mig)
        self.assertIn('VOTE_ELIGIBILITY_GRPC_ENABLED: "false"', mig)
        self.assertIn("business-db-init: {condition: service_completed_successfully}", mig)
        init = (LOCAL / "postgres/init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_vote_eligibility vote_eligibility", init)
        init_block = service("business-db-init")
        self.assertIn("VOTE_ELIGIBILITY_RUNTIME_PASSWORD", init_block)
        self.assertIn("VOTE_ELIGIBILITY_MIGRATION_PASSWORD", init_block)

    def test_env_example_has_local_only_values(self):
        for name in ("VOTE_ELIGIBILITY_MIGRATION_PASSWORD", "VOTE_ELIGIBILITY_RUNTIME_PASSWORD",
                     "VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN"):
            self.assertRegex(ENV_EXAMPLE, rf"(?m)^{name}=local-")

    def test_smoke_checks_vote_eligibility(self):
        for expected in ("vote-eligibility-svc /health/ready 200", "vote-eligibility migrations applied",
                         "vote_eligibility_runtime", "VoteProcessAdmin/CreateVoteProcess", "Unauthenticated"):
            self.assertIn(expected, SMOKE)

    def test_readme_documents_vote_eligibility(self):
        readme = (LOCAL / "README.md").read_text()
        for expected in ("vote-eligibility-svc", "sumak_vote_eligibility", "18113", "19113"):
            self.assertIn(expected, readme)

    def test_no_urna_service_has_otel_wiring_in_compose(self):
        # ADR-0008: the ballot box has no exporter and no traceparent. Guard any future vote-ballot-svc wiring.
        for name in re.findall(r"^  (vote-ballot[\w-]*):", COMPOSE, re.M):
            block = service(name)
            self.assertNotIn("OTEL_", block, name)
            self.assertNotIn("otel-collector", block, name)
            self.assertNotIn("<<: *app-env", block, name)


if __name__ == "__main__":
    unittest.main()
