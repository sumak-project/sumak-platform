import importlib.util
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "scripts/ci/detect_changes.py"
SPEC = importlib.util.spec_from_file_location("detect_changes", SCRIPT)
detect_changes = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(detect_changes)


class PathRoutingTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.config = self.root / "path-routing.json"
        self.config.write_text(json.dumps({
            "contractSourcePrefixes": ["contracts/protobuf/"],
            "contractConsumers": {
                "contracts/protobuf/identity.proto": [":services:identity"]
            },
        }))
        self.project = self.root / "services/identity"
        self.project.mkdir(parents=True)
        (self.project / "build.gradle").touch()
        self.config_patch = patch.object(detect_changes, "ROUTING_CONFIG", self.config)
        self.config_patch.start()
        self.root_patch = patch.object(detect_changes, "REPOSITORY", self.root)
        self.root_patch.start()

    def tearDown(self):
        self.root_patch.stop()
        self.config_patch.stop()
        self.temp.cleanup()

    def test_repository_works_contracts_route_the_works_command_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            for source in ("contracts/protobuf/works/v1/works_service.proto",
                           "contracts/events/works-v1.asyncapi.yaml",
                           "contracts/protobuf/identity/v1/identity_service.proto"):
                result = detect_changes.route([source])
                self.assertIn(":services:works-svc:check", result["gradle_tasks"].split())
                self.assertEqual(result["blocked"], "false")

    def test_repository_media_contract_routes_the_media_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            for source in ("contracts/protobuf/media/v1/media_service.proto",
                           "contracts/events/media-v1.asyncapi.yaml",
                           "contracts/protobuf/identity/v1/identity_service.proto"):
                result = detect_changes.route([source])
                self.assertIn(":services:media-svc:check", result["gradle_tasks"].split())
                self.assertEqual(result["blocked"], "false")

    def test_repository_registry_contract_routes_the_registry_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            result = detect_changes.route(["contracts/protobuf/registry/v1/registry_service.proto"])
            self.assertIn(":services:registry-svc:check", result["gradle_tasks"].split())
            self.assertEqual(result["blocked"], "false")

    def test_repository_vote_eligibility_contract_routes_the_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            result = detect_changes.route(["contracts/protobuf/voteeligibility/v1/vote_eligibility_service.proto"])
            self.assertIn(":services:vote-eligibility-svc:check", result["gradle_tasks"].split())
            self.assertEqual(result["blocked"], "false")

    def test_repository_vote_tally_contract_routes_the_vote_tally_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            result = detect_changes.route(["contracts/protobuf/votetally/v1/vote_tally_service.proto"])
            self.assertIn(":services:vote-tally-svc:check", result["gradle_tasks"].split())
            self.assertEqual(result["blocked"], "false")

    def test_repository_ballot_contract_routes_the_vote_ballot_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            result = detect_changes.route(["contracts/protobuf/ballot/v1/ballot_service.proto"])
            self.assertIn(":services:vote-ballot-svc:check", result["gradle_tasks"].split())
            # vote-eligibility-svc compiles the ballot contract as an InstallBallotSnapshot client (SCRUM-408).
            self.assertIn(":services:vote-eligibility-svc:check", result["gradle_tasks"].split())
            self.assertEqual(result["blocked"], "false")

    def test_repository_budget_contracts_route_the_budget_service(self):
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          Path(__file__).resolve().parents[1] / "config/ci/path-routing.json"), \
                patch.object(detect_changes, "REPOSITORY", Path(__file__).resolve().parents[1]):
            for source in ("contracts/protobuf/budget/v1/budget_service.proto",
                           "contracts/events/budget-v1.asyncapi.yaml",
                           "contracts/protobuf/identity/v1/identity_service.proto"):
                result = detect_changes.route([source])
                self.assertIn(":services:budget-svc:check", result["gradle_tasks"].split())
                self.assertEqual(result["blocked"], "false")

    def test_direct_gradle_component_source_routes_only_component(self):
        result = detect_changes.route(["services/identity/src/main/Example.java"])
        self.assertEqual(result["gradle_tasks"], ":services:identity:check")

    def test_shared_gradle_input_routes_all_projects(self):
        result = detect_changes.route(["gradle/libs.versions.toml"])
        self.assertEqual(result["gradle_tasks"], "check")
        self.assertEqual(result["gradle_dependency_inputs_changed"], "true")

    def test_recursive_terraform_path_is_detected(self):
        self.assertEqual(
            detect_changes.route(["infra/modules/network/nested/main.tf"])["terraform_changed"],
            "true",
        )

    def test_explicit_contract_mapping_routes_consumer(self):
        result = detect_changes.route(["contracts/protobuf/identity.proto"])
        self.assertEqual(result["gradle_tasks"], ":services:identity:check")
        self.assertEqual(result["blocked"], "false")

    def test_repository_identity_contract_mappings_route_valid_gradle_consumers(self):
        repository = Path(__file__).resolve().parents[1]
        config = json.loads(
            (repository / "config/ci/path-routing.json").read_text(encoding="utf-8")
        )
        expected = {
            "contracts/graphql/identity-v1.graphqls": [
                ":services:identity-svc",
                ":platform:api-gateway",
                ":platform:bff-admin",
            ],
            "contracts/protobuf/identity/v1/identity_service.proto": [
                ":services:identity-svc",
                ":services:config-svc",
                ":platform:bff-admin",
                ":services:works-svc",
                ":services:budget-svc",
                ":services:media-svc",
            ],
        }
        self.assertEqual(
            {path: config["contractConsumers"][path] for path in expected},
            expected,
        )

        with patch.object(detect_changes, "ROUTING_CONFIG",
                          repository / "config/ci/path-routing.json"), \
             patch.object(detect_changes, "REPOSITORY", repository):
            for source, consumers in expected.items():
                with self.subTest(source=source):
                    result = detect_changes.route([source])
                    tasks = " ".join(
                        f"{consumer}:check" for consumer in sorted(consumers)
                    )
                    self.assertEqual(result["gradle_tasks"], tasks)
                    self.assertEqual(result["blocked"], "false")
                    self.assertEqual(result["blocked_reason"], "")

    def test_repository_config_contract_mappings_route_config_service(self):
        repository = Path(__file__).resolve().parents[1]
        config = json.loads(
            (repository / "config/ci/path-routing.json").read_text(encoding="utf-8")
        )
        expected = {
            "contracts/graphql/config-v1.graphqls": [
                ":services:config-svc",
                ":platform:bff-admin",
            ],
            "contracts/protobuf/config/v1/config_service.proto": [
                ":services:config-svc",
                ":platform:bff-admin",
            ],
        }
        self.assertEqual(
            {path: config["contractConsumers"][path] for path in expected},
            expected,
        )

        with patch.object(detect_changes, "ROUTING_CONFIG",
                          repository / "config/ci/path-routing.json"), \
             patch.object(detect_changes, "REPOSITORY", repository):
            for source, consumers in expected.items():
                with self.subTest(source=source):
                    result = detect_changes.route([source])
                    tasks = " ".join(
                        f"{consumer}:check" for consumer in sorted(consumers)
                    )
                    self.assertEqual(result["gradle_tasks"], tasks)
                    self.assertEqual(result["blocked"], "false")
                    self.assertEqual(result["blocked_reason"], "")

    def test_repository_notification_contract_mappings_route_bff_admin(self):
        repository = Path(__file__).resolve().parents[1]
        config = json.loads(
            (repository / "config/ci/path-routing.json").read_text(encoding="utf-8")
        )
        expected = {
            "contracts/graphql/notification-v1.graphqls": [
                ":services:notification-svc",
                ":platform:bff-admin",
            ],
            "contracts/protobuf/notification/v1/notification_service.proto": [
                ":services:notification-svc",
                ":platform:bff-admin",
            ],
        }
        self.assertEqual(
            {path: config["contractConsumers"][path] for path in expected},
            expected,
        )

        with patch.object(detect_changes, "ROUTING_CONFIG",
                          repository / "config/ci/path-routing.json"), \
             patch.object(detect_changes, "REPOSITORY", repository):
            for source, consumers in expected.items():
                with self.subTest(source=source):
                    result = detect_changes.route([source])
                    tasks = " ".join(
                        f"{consumer}:check" for consumer in sorted(consumers)
                    )
                    self.assertEqual(result["gradle_tasks"], tasks)
                    self.assertEqual(result["blocked"], "false")
                    self.assertEqual(result["blocked_reason"], "")

    def test_repository_openapi_webhook_mapping_routes_config_service(self):
        repository = Path(__file__).resolve().parents[1]
        config = json.loads(
            (repository / "config/ci/path-routing.json").read_text(encoding="utf-8")
        )
        expected = {
            "contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml": [
                ":services:config-svc",
                ":platform:api-gateway",
            ],
        }
        self.assertEqual(
            {path: config["contractConsumers"][path] for path in expected},
            expected,
        )

        with patch.object(detect_changes, "ROUTING_CONFIG",
                          repository / "config/ci/path-routing.json"), \
             patch.object(detect_changes, "REPOSITORY", repository):
            for source, consumers in expected.items():
                with self.subTest(source=source):
                    result = detect_changes.route([source])
                    tasks = " ".join(
                        f"{consumer}:check" for consumer in sorted(consumers)
                    )
                    self.assertEqual(result["gradle_tasks"], tasks)
                    self.assertEqual(result["blocked"], "false")
                    self.assertEqual(result["blocked_reason"], "")

    def test_geo_contracts_route_the_geo_service(self):
        repository = Path(__file__).resolve().parents[1]
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          repository / "config/ci/path-routing.json"), \
             patch.object(detect_changes, "REPOSITORY", repository):
            for source in ("contracts/events/geo-v1.asyncapi.yaml",
                           "contracts/protobuf/geo/v1/geo_service.proto",
                           "contracts/events/incident-v1.asyncapi.yaml"):
                with self.subTest(source=source):
                    result = detect_changes.route([source])
                    self.assertIn(":services:geo-svc:check", result["gradle_tasks"].split())
                    self.assertEqual(result["blocked"], "false")

    def test_missing_and_invalid_contract_mapping_block(self):
        for source, mapping in (
            ("contracts/protobuf/unmapped.proto", {}),
            ("contracts/protobuf/identity.proto", {
                "contracts/protobuf/identity.proto": [":services:missing"]
            }),
        ):
            self.config.write_text(json.dumps({
                "contractSourcePrefixes": ["contracts/protobuf/"],
                "contractConsumers": mapping,
            }))
            result = detect_changes.route([source])
            self.assertEqual(result["blocked"], "true")
            self.assertIn("BLOCKED:", result["blocked_reason"])

    def test_planned_consumer_resolves_until_it_has_a_build_file(self):
        pending = self.root / "services/pending"
        pending.mkdir()
        self.config.write_text(json.dumps({
            "contractSourcePrefixes": ["contracts/protobuf/"],
            "contractConsumers": {},
            "plannedContractConsumers": {
                "contracts/protobuf/pending.proto": [":services:pending"]
            },
        }))
        result = detect_changes.route(["contracts/protobuf/pending.proto"])
        self.assertEqual((result["blocked"], result["gradle_tasks"]), ("false", ""))

        (pending / "build.gradle").touch()
        result = detect_changes.route(["contracts/protobuf/pending.proto"])
        self.assertEqual(result["blocked"], "true")

    def test_every_repository_contract_is_routed_without_blocking(self):
        repository = Path(__file__).resolve().parents[1]
        sources = [
            path.relative_to(repository).as_posix()
            for folder in ("events", "graphql", "openapi-webhooks", "protobuf")
            for path in (repository / "contracts" / folder).rglob("*")
            if path.is_file() and path.name != ".gitkeep"
        ]
        with patch.object(detect_changes, "ROUTING_CONFIG",
                          repository / "config/ci/path-routing.json"), \
             patch.object(detect_changes, "REPOSITORY", repository):
            result = detect_changes.route(sources)
        self.assertEqual(result["blocked_reason"], "")

    def test_deleted_file_is_included_by_git_diff_filter(self):
        with patch.object(detect_changes.subprocess, "run") as run:
            run.return_value.stdout = "services/identity/build.gradle\n"
            self.assertEqual(
                detect_changes.changed_paths("base", "head"),
                ["services/identity/build.gradle"],
            )
            command = run.call_args.args[0]
            self.assertIn("--diff-filter=ACMRTD", command)

    def test_workflow_writes_outputs_and_fails_blocked_mapping(self):
        output = self.root / "github-output"
        with patch.object(detect_changes, "changed_paths",
                          return_value=["contracts/protobuf/unmapped.proto"]), \
             patch("sys.argv", ["detect_changes.py", "--base", "base", "--head", "head",
                                "--github-output", str(output)]), \
             patch("sys.stderr"):
            self.assertEqual(detect_changes.main(), 2)
        contents = output.read_text()
        self.assertIn("gradle_tasks=", contents)
        self.assertIn("blocked=true", contents)
        self.assertIn("blocked_reason=BLOCKED:", contents)


if __name__ == "__main__":
    unittest.main()
