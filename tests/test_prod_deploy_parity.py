"""PROD deploy inputs mirror QA without QA identifiers (SCRUM-297). No AWS, no cluster."""
from __future__ import annotations

import json
import re
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
sys.path.insert(0, str(REPO_ROOT / "tests"))
import deploy  # noqa: E402
import environments  # noqa: E402
import test_sumak_deploy as base  # noqa: E402

QA_ACCOUNT, PROD_ACCOUNT = "183172833766", "369879349549"
PROD_IMAGES = {"identity-svc", "config-svc", "citizen-profile-svc", "bff-admin", "api-gateway", "keycloak", "kafka"}


def prod_files():
    return [p for d in ("config/prod", "infra/k8s/prod") for p in (REPO_ROOT / d).rglob("*") if p.is_file()]


class ProdParityTest(unittest.TestCase):
    def test_every_component_has_files_in_qa_and_prod(self):
        for env in ("qa", "prod"):
            components = deploy.select_components(None, env)
            for rel in deploy.required_files(env, components):
                self.assertTrue((REPO_ROOT / rel).is_file(), rel)
        self.assertEqual(set(deploy.release_names("prod")), PROD_IMAGES)
        self.assertEqual(set(deploy.select_components(None, "qa")), set(deploy.ALL_COMPONENTS))

    def test_prod_inventory_and_only_reject_notification_and_rabbitmq(self):
        self.assertEqual(set(deploy.select_components(None, "prod")) - {"grpc-headless"}, PROD_IMAGES)
        for name in ("notification-svc", "rabbitmq"):
            with self.subTest(name=name), self.assertRaises(deploy.DeployError):
                deploy.select_components(name, "prod")

    def test_prod_account_in_accounts_map(self):
        self.assertIn('accountId: "%s"' % PROD_ACCOUNT, (REPO_ROOT / "infra/accounts-map.yaml").read_text())

    def test_no_qa_identifiers_or_foreign_account_ids(self):
        for path in prod_files():
            text = path.read_text()
            self.assertNotIn(QA_ACCOUNT, text, str(path))
            self.assertNotIn("sumak-qa", text, str(path))
            self.assertNotIn("/qa/", text, str(path))
            for acc in re.findall(r"(?<![0-9])[0-9]{12}(?![0-9])", text):
                self.assertEqual(acc, PROD_ACCOUNT, str(path))

    def test_prod_values_use_prod_repository_and_placeholder_digest(self):
        for c in PROD_IMAGES - {"keycloak", "kafka"}:
            text = (REPO_ROOT / ("config/prod/" + c + "-values.yaml")).read_text()
            self.assertIn("repository: %s.dkr.ecr.us-east-1.amazonaws.com/sumak/prod/%s\n" % (PROD_ACCOUNT, c), text)
            self.assertIn("digest: sha256:" + "0" * 64, text)  # placeholder; deploy.py always overrides it

    def test_prod_manifests_use_prod_namespace(self):
        for c in ("kafka", "keycloak", "grpc-headless"):
            text = (REPO_ROOT / ("infra/k8s/prod/" + c + ".yaml")).read_text()
            self.assertIn("namespace: sumak-prod", text)
            self.assertNotIn("namespace: sumak-dev", text)
        self.assertFalse((REPO_ROOT / "infra/k8s/prod/rabbitmq.yaml").exists())

    def test_prod_realm_has_no_demo_users_or_literal_secrets(self):
        realm = json.loads((REPO_ROOT / "infra/k8s/prod/sumak-prod-realm.json").read_text())
        self.assertEqual(realm["realm"], "sumak-prod")
        self.assertEqual([u["username"] for u in realm["users"]],
                         ["service-account-identity-svc-admin"])
        self.assertNotIn("DEMO_USER_PASSWORD", json.dumps(realm))
        for c in realm["clients"]:
            if c.get("secret"):
                self.assertRegex(c["secret"], r"^\$\{[A-Z_]+\}$")
        self.assertFalse((REPO_ROOT / "infra/k8s/prod/seed_demo_superadmin.sql").exists())

    def test_prod_dry_run_passes_local_checks_without_calls(self):
        with tempfile.TemporaryDirectory() as root:
            for d in ("config/prod", "infra/k8s/prod", "infra/helm/service"):
                shutil.copytree(REPO_ROOT / d, Path(root) / d)
            (Path(root) / ".sumak").mkdir()
            (Path(root) / ".sumak/digests-prod.json").write_text(json.dumps(
                {k: v for k, v in base.DIGEST.items() if k in PROD_IMAGES}))
            fake = base.Fake(account=PROD_ACCOUNT)
            out = []
            rc = deploy.run_deploy(environments.ENVIRONMENTS["prod"], PROD_ACCOUNT, {"AWS_CONFIG_FILE": "/x"}, root,
                                   runner=fake, emit=out.append, settings={}, dry_run=True)
            self.assertEqual(rc, 0)
            self.assertEqual(fake.calls, [])
            self.assertTrue(any("sumak/prod/api-gateway@" in l for l in out))

    def test_prod_full_dry_run_needs_all_seven_digests_and_no_notify_or_rabbit(self):
        with tempfile.TemporaryDirectory() as root:
            for d in ("config/prod", "infra/k8s/prod", "infra/helm/service"):
                shutil.copytree(REPO_ROOT / d, Path(root) / d)
            (Path(root) / ".sumak").mkdir()
            incomplete = {k: v for k, v in base.DIGEST.items() if k in PROD_IMAGES}
            del incomplete["citizen-profile-svc"]
            (Path(root) / ".sumak/digests-prod.json").write_text(json.dumps(incomplete))
            fake = base.Fake(account=PROD_ACCOUNT)
            with self.assertRaises(deploy.DeployError):
                deploy.run_deploy(environments.ENVIRONMENTS["prod"], PROD_ACCOUNT, {"AWS_CONFIG_FILE": "/x"}, root,
                                  runner=fake, emit=lambda _line: None, settings={}, dry_run=True)
            self.assertEqual(fake.calls, [])


if __name__ == "__main__":
    unittest.main()
