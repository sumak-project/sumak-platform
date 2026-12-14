from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[1]


class CitizenRegistrationContractTest(unittest.TestCase):
    def test_graphql_registration_routing_and_fields(self):
        schema = (ROOT / "contracts/graphql/citizen-registration-v1.graphqls").read_text()
        self.assertRegex(schema, r"extend\s+type\s+Mutation\s*\{[^}]*registerCitizen")
        for field in ("commandId", "cedula", "firstNames", "lastNames", "email", "password"):
            self.assertRegex(schema, rf"\b{field}\s*:\s*\w+!")

    def test_proto_registration_service_rpc_and_fields(self):
        proto = (ROOT / "contracts/protobuf/identity/v1/citizen_registration.proto").read_text()
        self.assertRegex(proto, r"service\s+CitizenRegistrationService\s*\{[^}]*rpc\s+RegisterCitizen")
        self.assertRegex(proto, r"rpc\s+RegisterCitizen\s*\(RegisterCitizenRequest\)\s+returns\s+\(RegisterCitizenResponse\)")
        for field in ("command_id", "cedula", "first_names", "last_names", "email", "password"):
            self.assertRegex(proto, rf"\b{field}\s*=\s*\d+\s*;")


if __name__ == "__main__":
    unittest.main()
