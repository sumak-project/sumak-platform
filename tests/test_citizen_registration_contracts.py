from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]


class CitizenRegistrationContractTest(unittest.TestCase):
    def test_graphql_registration_routing_and_fields(self):
        schema = (ROOT / "contracts/graphql/citizen-registration-v1.graphqls").read_text()
        self.assertRegex(schema, r"(?m)^# import identity-v1\.graphqls\s*$")
        self.assertRegex(schema, r"extend\s+type\s+Mutation\s*\{[^}]*registerCitizen")
        mutations = re.findall(
            r"(?m)^\s*(\w+)\s*\([^)]*\)\s*:\s*[\w\[\]!]+", schema
        )
        self.assertEqual(mutations, ["registerCitizen"])
        for field in ("commandId", "cedula", "firstNames", "lastNames", "email", "password"):
            self.assertRegex(schema, rf"\b{field}\s*:\s*\w+!")

    def test_proto_registration_service_rpc_and_fields(self):
        proto = (ROOT / "contracts/protobuf/identity/v1/citizen_registration.proto").read_text()
        self.assertNotRegex(proto, r"(?m)^\s*import\s+")
        self.assertRegex(proto, r"service\s+CitizenRegistrationService\s*\{[^}]*rpc\s+RegisterCitizen")
        self.assertRegex(proto, r"rpc\s+RegisterCitizen\s*\(RegisterCitizenRequest\)\s+returns\s+\(RegisterCitizenResponse\)")
        context = re.search(
            r"message\s+RegisterCitizenRequest\s*\{(?P<body>.*?)\n\}", proto, re.DOTALL
        )
        self.assertIsNotNone(context)
        self.assertRegex(
            context.group("body"),
            r"message\s+Context\s*\{\s*string\s+request_id\s*=\s*1\s*;\s*\}",
        )
        self.assertRegex(context.group("body"), r"\bContext\s+context\s*=\s*1\s*;")
        for field in ("command_id", "cedula", "first_names", "last_names", "email", "password"):
            self.assertRegex(context.group("body"), rf"\b{field}\s*=\s*\d+\s*;")


if __name__ == "__main__":
    unittest.main()
