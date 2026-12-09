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
    "CITIZEN", "SUPER_ADMINISTRATOR", "WORKS_AND_FINANCE_ADMINISTRATOR",
    "INCIDENTS_AND_COMPLAINTS_OPERATOR",
    "SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION",
}
STATUSES = {"PRE_REGISTERED", "PENDING", "ACTIVE", "SUSPENDED"}
EVENT_FIELDS = {
    "IdentityLinked": {"accountRef", "channel", "status", "version"},
    "RoleAssignmentChanged": {"accountRef", "authorizationVersion", "affectedScopeRef"},
    "AccountSuspended": {"accountRef", "status", "authorizationVersion"},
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
        status_body = re.search(r"enum InstitutionalUserStatus\s*\{([^}]*)\}", source, re.S)
        self.assertEqual(STATUSES, set(status_body.group(1).split()))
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
        statuses = re.findall(r"INSTITUTIONAL_USER_STATUS_([A-Z_]+)\s*=", source)
        self.assertEqual(STATUSES | {"UNSPECIFIED"}, set(statuses))
        summary = re.search(r"message AccountSummary\s*\{([^}]*)\}", source, re.S).group(1)
        self.assertEqual(
            {"account_ref", "issuer", "staff_subject", "status", "roles", "version"},
            set(re.findall(r"(\w+)\s*=\s*\d+;", summary)),
        )
        self.assertIn("repeated AccountSummary users", source)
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
        schemas = serialized.split("  schemas:", 1)[1]
        for event, fields in EVENT_FIELDS.items():
            block = re.search(rf"(?ms)^    {event}:\n(.*?)(?=^    \w|\Z)", schemas).group(1)
            required = re.search(r"required: \[([^\]]*)\]", block).group(1)
            self.assertEqual(fields, set(required.split(", ")), event)
            self.assertEqual(fields, set(re.findall(r"(?m)^            (\w+):", block)), event)
        self.assertIn("enum: [PENDING, ACTIVE, SUSPENDED]", schemas)
        self.assertIsNone(FORBIDDEN.search(serialized))
        readme = README.read_text()
        self.assertIn("compiler-manifest.json", readme)
        self.assertIn("NOT_RUN", readme)
        self.assertIsNone(FORBIDDEN.search(readme))


if __name__ == "__main__":
    unittest.main()
