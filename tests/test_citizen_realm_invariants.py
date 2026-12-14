"""Static security invariants for the synthetic citizen Keycloak imports."""

import json
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
REALMS = {
    "local": ROOT / "infra/local/keycloak/sumak-dev-realm.json",
    "dev": ROOT / "infra/k8s/dev/sumak-dev-realm.json",
    "qa": ROOT / "infra/k8s/qa/sumak-qa-realm.json",
    "prod": ROOT / "infra/k8s/prod/sumak-prod-realm.json",
}


def load_realm(path):
    return json.loads(path.read_text())


class CitizenRealmInvariantTest(unittest.TestCase):
    def test_demo_citizen_is_password_configured_only_in_local_dev_and_qa(self):
        demo_cedula = "9999999901"
        for environment in ("local", "dev", "qa"):
            with self.subTest(environment=environment):
                users = load_realm(REALMS[environment])["users"]
                citizen = [user for user in users if user["username"] == "9999999901"]
                self.assertEqual(len(citizen), 1)
                self.assertNotIn("id", citizen[0], "Keycloak must generate the subject")
                self.assertTrue(citizen[0]["enabled"])
                self.assertEqual(
                    citizen[0]["credentials"],
                    [{"type": "password", "value": "${DEMO_USER_PASSWORD}", "temporary": False}],
                )
                self.assertEqual(citizen[0].get("realmRoles"), ["CITIZEN"])
                self.assertFalse(citizen[0].get("clientRoles"))
                self.assertFalse(citizen[0].get("groups"))
        external_seed = (ROOT / "infra/local/seed/gad-external.sql").read_text()
        self.assertNotIn(demo_cedula, external_seed)

    def test_cli_imports_preserve_the_existing_local_client_and_add_dev_client(self):
        local_clients = {c["clientId"] for c in load_realm(REALMS["local"])["clients"]}
        self.assertIn("sumak-local-cli", local_clients)
        self.assertIn("sumak-dev-cli", local_clients)

        for environment in ("dev", "qa"):
            with self.subTest(environment=environment):
                clients = {
                    c["clientId"] for c in load_realm(REALMS[environment])["clients"]
                }
                self.assertIn(f"sumak-{environment}-cli", clients)

    def test_prod_has_no_demo_citizen_or_demo_password_reference(self):
        realm = load_realm(REALMS["prod"])
        self.assertNotIn(
            "demo-ciudadano-1", {user["username"] for user in realm["users"]}
        )
        self.assertNotIn("DEMO_USER_PASSWORD", json.dumps(realm))

    def test_citizen_realm_role_is_defined_once_and_non_composite_in_all_realms(self):
        for environment, path in REALMS.items():
            with self.subTest(environment=environment):
                realm = load_realm(path)
                roles = [
                    role for role in realm.get("roles", {}).get("realm", [])
                    if role["name"] == "CITIZEN"
                ]
                self.assertEqual(len(roles), 1)
                self.assertFalse(roles[0].get("composite", False))
                citizen_users = [
                    user for user in realm["users"]
                    if "CITIZEN" in user.get("realmRoles", [])
                ]
                self.assertEqual(len(citizen_users), 0 if environment == "prod" else 1)

    def test_citizen_mobile_client_is_public_and_allows_direct_grants(self):
        for environment in ("local", "dev", "qa"):
            with self.subTest(environment=environment):
                realm = load_realm(REALMS[environment])
                expected_client_id = f"{realm['realm']}-cli"
                clients = [
                    client
                    for client in realm["clients"]
                    if client["clientId"] == expected_client_id
                ]
                self.assertEqual(len(clients), 1)
                self.assertTrue(clients[0]["publicClient"])
                self.assertTrue(clients[0]["directAccessGrantsEnabled"])
