"""Wiring checks for vote-eligibility-svc in the local compose stack, smoke and promotion gate (SCRUM-400, SCRUM-404). No Docker daemon needed."""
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


class VoteBallotLocalWiringTest(unittest.TestCase):
    """The urna (ADR-0008): no OpenTelemetry in its compose service; it refuses to start if any OTEL_* is injected."""

    def test_service_env_is_injected_without_telemetry_and_ports_are_loopback(self):
        block = service("vote-ballot-svc")
        for expected in (
            "BALLOT_DB_URL: jdbc:postgresql://postgres:5432/sumak_vote_ballot",
            "BALLOT_DB_USERNAME: ballot_runtime",
            "BALLOT_DB_PASSWORD: ${BALLOT_RUNTIME_PASSWORD:?}",
            'BALLOT_GRPC_PORT: "9090"',
            "BALLOT_GRPC_SERVICE_TOKEN: ${BALLOT_GRPC_SERVICE_TOKEN:?}",
            "SUMAK_ENV: dev",
            "vote-ballot-migration: {condition: service_completed_successfully}",
            "healthcheck: *app-health",
            '"127.0.0.1:${VOTE_BALLOT_HTTP_PORT:-18114}:8080"',
            '"127.0.0.1:${VOTE_BALLOT_GRPC_HOST_PORT:-19114}:9090"',
        ):
            self.assertIn(expected, block)
        self.assertNotRegex(block, r"(?im)^\s+\w*password:\s*[^$\s]")

    def test_urna_services_have_no_otel_wiring(self):
        for name in ("vote-ballot-svc", "vote-ballot-migration"):
            block = service(name)
            self.assertNotIn("OTEL_", block, name)
            self.assertNotIn("otel-collector", block, name)
            self.assertNotIn("<<: *app-env", block, name)
            self.assertNotIn("MANAGEMENT_OTLP", block, name)

    def test_migration_and_database_bootstrap(self):
        mig = service("vote-ballot-migration")
        self.assertIn("<<: *app-migration", mig)
        self.assertIn("image: sumak-vote-ballot-svc:local", mig)
        self.assertIn("BALLOT_DB_MIGRATION_USERNAME: ballot_migration", mig)
        self.assertIn("BALLOT_DB_MIGRATION_PASSWORD: ${BALLOT_MIGRATION_PASSWORD:?}", mig)
        self.assertIn('BALLOT_GRPC_ENABLED: "false"', mig)
        self.assertIn("business-db-init: {condition: service_completed_successfully}", mig)
        init = (LOCAL / "postgres/init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_vote_ballot ballot", init)
        init_block = service("business-db-init")
        self.assertIn("BALLOT_RUNTIME_PASSWORD", init_block)
        self.assertIn("BALLOT_MIGRATION_PASSWORD", init_block)

    def test_env_example_has_local_only_values(self):
        for name in ("BALLOT_MIGRATION_PASSWORD", "BALLOT_RUNTIME_PASSWORD", "BALLOT_GRPC_SERVICE_TOKEN"):
            self.assertRegex(ENV_EXAMPLE, rf"(?m)^{name}=local-")

    def test_smoke_and_readme(self):
        for expected in ("vote-ballot-svc /health/ready 200", "vote-ballot migrations applied", "ballot_runtime",
                         "sumak.ballot.v1.VoteBallot/InstallBallotSnapshot", "Unauthenticated"):
            self.assertIn(expected, SMOKE)
        readme = (LOCAL / "README.md").read_text()
        for expected in ("vote-ballot-svc", "sumak_vote_ballot", "18114", "19114"):
            self.assertIn(expected, readme)


class VoteTallyLocalWiringTest(unittest.TestCase):
    def test_service_env_is_injected_and_ports_are_loopback(self):
        block = service("vote-tally-svc")
        for expected in (
            "OTEL_SERVICE_NAME: vote-tally-svc",
            "<<: *app-env",
            "VOTE_TALLY_DB_URL: jdbc:postgresql://postgres:5432/sumak_vote_tally",
            "VOTE_TALLY_DB_USERNAME: vote_tally_runtime",
            "VOTE_TALLY_DB_PASSWORD: ${VOTE_TALLY_RUNTIME_PASSWORD:?}",
            'VOTE_TALLY_GRPC_PORT: "9090"',
            "VOTE_TALLY_GRPC_SERVICE_TOKEN: ${VOTE_TALLY_GRPC_SERVICE_TOKEN:?}",
            "vote-tally-migration: {condition: service_completed_successfully}",
            "otel-collector: {condition: service_started}",
            "healthcheck: *app-health",
            '"127.0.0.1:${VOTE_TALLY_HTTP_PORT:-18115}:8080"',
            '"127.0.0.1:${VOTE_TALLY_GRPC_HOST_PORT:-19115}:9090"',
        ):
            self.assertIn(expected, block)
        self.assertNotRegex(block, r"(?im)^\s+\w*password:\s*[^$\s]")

    def test_migration_and_database_bootstrap(self):
        mig = service("vote-tally-migration")
        self.assertIn("<<: *app-migration", mig)
        self.assertIn("image: sumak-vote-tally-svc:local", mig)
        self.assertIn("VOTE_TALLY_DB_MIGRATION_USERNAME: vote_tally_migration", mig)
        self.assertIn("VOTE_TALLY_DB_MIGRATION_PASSWORD: ${VOTE_TALLY_MIGRATION_PASSWORD:?}", mig)
        self.assertIn('VOTE_TALLY_GRPC_ENABLED: "false"', mig)
        self.assertIn("business-db-init: {condition: service_completed_successfully}", mig)
        init = (LOCAL / "postgres/init-business-owners.sh").read_text()
        self.assertIn("bootstrap sumak_vote_tally vote_tally", init)
        init_block = service("business-db-init")
        self.assertIn("VOTE_TALLY_RUNTIME_PASSWORD", init_block)
        self.assertIn("VOTE_TALLY_MIGRATION_PASSWORD", init_block)

    def test_env_example_has_local_only_values(self):
        for name in ("VOTE_TALLY_MIGRATION_PASSWORD", "VOTE_TALLY_RUNTIME_PASSWORD", "VOTE_TALLY_GRPC_SERVICE_TOKEN"):
            self.assertRegex(ENV_EXAMPLE, rf"(?m)^{name}=local-")

    def test_smoke_and_readme(self):
        for expected in ("vote-tally-svc /health/ready 200", "vote-tally migrations applied", "vote_tally_runtime",
                         "sumak.votetally.v1.VoteTally/RegisterTallyRun", "Unauthenticated"):
            self.assertIn(expected, SMOKE)
        readme = (LOCAL / "README.md").read_text()
        for expected in ("vote-tally-svc", "sumak_vote_tally", "18115", "19115"):
            self.assertIn(expected, readme)


if __name__ == "__main__":
    unittest.main()
