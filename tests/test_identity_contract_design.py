"""Regression checks for the frozen, design-only identity contract slice."""

import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
GRAPHQL = ROOT / "contracts/graphql/identity-v1.graphqls"
PROTO = ROOT / "contracts/protobuf/identity/v1/identity_service.proto"
EVENTS = ROOT / "contracts/events/identity-v1.asyncapi.yaml"
README = ROOT / "contracts/identity/README.md"
OPERATIONS = {
    "myAdminIdentity", "institutionalUsers", "linkInstitutionalUser",
    "assignInstitutionalRoles", "setInstitutionalUserStatus",
}
ROLES = {
    "SUPER_ADMINISTRATOR", "PARTICIPATORY_BUDGET_TECHNICIAN",
    "PUBLIC_WORKS_SUPERVISOR", "TERRITORIAL_AGENT", "AUTHORITY_VIEWER",
}
FORBIDDEN = re.compile(r"\b(?:cedula|cédula|national[_ ]identifier|token)\b", re.I)


class IdentityContractDesignTest(unittest.TestCase):
    def test_graphql_frozen_operations_roles_and_mutation_controls(self):
        source = GRAPHQL.read_text()
        names = set(re.findall(r"^\s{2}(\w+)\s*(?:\(|:)", source, re.M))
        self.assertTrue(OPERATIONS <= names)
        role_body = re.search(r"enum InstitutionalRole\s*\{([^}]*)\}", source, re.S)
        self.assertIsNotNone(role_body)
        self.assertEqual(ROLES, set(role_body.group(1).split()))
        for block in re.findall(r"input (?:LinkInstitutionalUserInput|AssignInstitutionalRolesInput|SetInstitutionalUserStatusInput)\s*\{([^}]*)\}", source, re.S):
            self.assertRegex(block, r"\bcommandId:\s*ID!")
            self.assertRegex(block, r"\bexpectedVersion:\s*Int!")
        self.assertIsNone(FORBIDDEN.search(source))

    def test_protobuf_package_rpc_controls_and_closed_role_enum(self):
        source = PROTO.read_text()
        self.assertRegex(source, r"package sumak\.auth\.v1;")
        rpcs = set(re.findall(r"\brpc\s+(\w+)\s*\(", source))
        self.assertEqual({x[0].upper() + x[1:] for x in OPERATIONS}, rpcs)
        for message in ("LinkInstitutionalUserRequest", "AssignInstitutionalRolesRequest", "SetInstitutionalUserStatusRequest"):
            block = re.search(rf"message {message}\s*\{{([^}}]*)\}}", source, re.S).group(1)
            self.assertRegex(block, r"\bint64 expected_version\s*=")
            self.assertRegex(block, r"\bstring command_id\s*=")
        enum = re.search(r"enum InstitutionalRole\s*\{([^}]*)\}", source, re.S).group(1)
        self.assertEqual(ROLES, {x.removeprefix("INSTITUTIONAL_ROLE_") for x in re.findall(r"INSTITUTIONAL_ROLE_[A-Z_]+", enum) if x != "INSTITUTIONAL_ROLE_UNSPECIFIED"})
        self.assertIsNone(FORBIDDEN.search(source))

    def test_asyncapi_v1_frozen_facts_minimal_fields_and_design_status(self):
        serialized = EVENTS.read_text()
        self.assertRegex(serialized, r"(?m)^  version: 1\.0\.0$")
        self.assertEqual(
            {"IdentityLinked", "RoleAssignmentChanged", "AccountSuspended"},
            set(re.findall(r"(?m)^    (\w+):\n      name:", serialized.split("  messages:", 1)[1].split("  schemas:", 1)[0])),
        )
        self.assertEqual(
            {"publishIdentityLinked", "publishRoleAssignmentChanged", "publishAccountSuspended"},
            set(re.findall(r"(?m)^  (publish\w+):$", serialized)),
        )
        self.assertIsNone(FORBIDDEN.search(serialized))
        readme = README.read_text()
        self.assertIn("BLOCKED_CONTRACT", readme)
        self.assertIn("NOT_RUN", readme)
        self.assertIsNone(FORBIDDEN.search(readme))


if __name__ == "__main__":
    unittest.main()
