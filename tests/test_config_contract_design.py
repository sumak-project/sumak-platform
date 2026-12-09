"""Regression checks for the frozen, design-only config contract slice (SCRUM-85)."""

import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
GRAPHQL = ROOT / "contracts/graphql/config-v1.graphqls"
PROTO = ROOT / "contracts/protobuf/config/v1/config_service.proto"
EVENTS = ROOT / "contracts/events/config-v1.asyncapi.yaml"
README = ROOT / "contracts/config/README.md"
CONTRACT_FILES = (GRAPHQL, PROTO, EVENTS)
QUERY_OPERATIONS = {"configuration", "ageThresholds", "featureAvailability"}
MUTATION_OPERATIONS = {"updateAgeThresholds"}
RPCS = {
    "Configuration", "AgeThresholds", "UpdateAgeThresholds",
    "FeatureAvailability", "GetEffectiveRule",
}
EVENT_NAME = "ConfigurationRulePublished"
EVENT_REQUIRED = {"ruleId", "ruleCode", "version", "effectiveFrom"}
EVENT_OPTIONAL = {"effectiveUntil"}
FORBIDDEN = re.compile(r"\b(?:cedula|cédula|national[_ ]identifier|token)\b", re.I)


def _type_body(source, name):
    match = re.search(rf"type {name}\s*\{{(.*?)^\}}", source, re.S | re.M)
    assert match is not None, name
    return match.group(1)


class ConfigContractDesignTest(unittest.TestCase):
    def test_graphql_exact_operations_and_mutation_controls(self):
        source = GRAPHQL.read_text(encoding="utf-8")
        query_names = set(re.findall(r"^  (\w+)\s*[(:]", _type_body(source, "Query"), re.M))
        mutation_names = set(re.findall(r"^  (\w+)\s*[(:]", _type_body(source, "Mutation"), re.M))
        self.assertEqual(QUERY_OPERATIONS, query_names)
        self.assertEqual(MUTATION_OPERATIONS, mutation_names)
        input_block = re.search(
            r"input UpdateAgeThresholdsInput\s*\{([^}]*)\}", source, re.S
        )
        self.assertIsNotNone(input_block)
        self.assertRegex(input_block.group(1), r"\bcommandId:\s*ID!")
        self.assertRegex(input_block.group(1), r"\bexpectedVersion:\s*Int!")
        self.assertIsNone(FORBIDDEN.search(source))

    def test_protobuf_package_exact_rpcs_and_update_request_controls(self):
        source = PROTO.read_text(encoding="utf-8")
        self.assertRegex(source, r"(?m)^package sumak\.config\.v1;$")
        rpcs = set(re.findall(r"\brpc\s+(\w+)\s*\(", source))
        self.assertEqual(RPCS, rpcs)
        block = re.search(r"message UpdateAgeThresholdsRequest\s*\{([^}]*)\}", source, re.S)
        self.assertIsNotNone(block)
        self.assertRegex(block.group(1), r"\bint64 expected_version\s*=")
        self.assertRegex(block.group(1), r"\bstring command_id\s*=")
        self.assertIsNone(FORBIDDEN.search(source))

    def test_asyncapi_single_event_required_fields_and_no_legacy_name(self):
        serialized = EVENTS.read_text(encoding="utf-8")
        components = serialized.split("components:", 1)[1]
        message_names = set(re.findall(r"(?m)^    (\w+):\n      name:", components))
        self.assertEqual({EVENT_NAME}, message_names)
        self.assertNotIn("ParameterChanged", serialized)
        schemas = components.split("  schemas:", 1)[1]
        event_block = schemas[schemas.index(f"    {EVENT_NAME}:"):]
        required_match = re.search(r"required: \[([^\]]*)\]", event_block)
        self.assertIsNotNone(required_match)
        self.assertEqual(EVENT_REQUIRED, set(required_match.group(1).split(", ")))
        properties = set(re.findall(r"(?m)^            (\w+):", event_block))
        self.assertTrue(EVENT_REQUIRED | EVENT_OPTIONAL <= properties)
        self.assertNotIn("effectiveUntil", required_match.group(1))
        self.assertIsNone(FORBIDDEN.search(serialized))

    def test_no_superseded_event_name_or_survey_age_field_in_contracts(self):
        for path in CONTRACT_FILES:
            with self.subTest(path=path.name):
                source = path.read_text(encoding="utf-8")
                self.assertNotIn("ParameterChanged", source)
                self.assertIsNone(re.search(r"survey", source, re.I))

    def test_readme_records_compiler_manifest_and_not_run_evidence(self):
        readme = README.read_text(encoding="utf-8")
        self.assertIn("compiler-manifest.json", readme)
        self.assertIn("NOT_RUN", readme)
        self.assertIsNone(FORBIDDEN.search(readme))


if __name__ == "__main__":
    unittest.main()
