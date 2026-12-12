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


def prod_files():
    return [p for d in ("config/prod", "infra/k8s/prod") for p in (REPO_ROOT / d).rglob("*") if p.is_file()]


class ProdParityTest(unittest.TestCase):
    def test_every_component_has_files_in_qa_and_prod(self):
        for env in ("qa", "prod"):
            for rel in deploy.required_files(env, deploy.ALL_COMPONENTS):
                self.assertTrue((REPO_ROOT / rel).is_file(), rel)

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
        for c in deploy.SERVICES + deploy.EDGE:
            text = (REPO_ROOT / ("config/prod/" + c + "-values.yaml")).read_text()
            self.assertIn("repository: %s.dkr.ecr.us-east-1.amazonaws.com/sumak/prod/%s\n" % (PROD_ACCOUNT, c), text)
            self.assertIn("digest: sha256:" + "0" * 64, text)  # placeholder; deploy.py always overrides it

    def test_prod_manifests_use_prod_namespace(self):
        for c in ("kafka", "rabbitmq", "keycloak", "grpc-headless"):
            text = (REPO_ROOT / ("infra/k8s/prod/" + c + ".yaml")).read_text()
            self.assertIn("namespace: sumak-prod", text)
            self.assertNotIn("namespace: sumak-dev", text)

    def test_prod_realm_has_no_demo_users_or_literal_secrets(self):
        realm = json.loads((REPO_ROOT / "infra/k8s/prod/sumak-prod-realm.json").read_text())
        self.assertEqual(realm["realm"], "sumak-prod")
        self.assertEqual([u["username"] for u in realm["users"]],
                         ["service-account-identity-svc-admin", "service-account-notification-svc-events"])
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
            (Path(root) / ".sumak/digests-prod.json").write_text(json.dumps(base.DIGEST))
            fake = base.Fake(account=PROD_ACCOUNT)
            out = []
            rc = deploy.run_deploy(environments.ENVIRONMENTS["prod"], PROD_ACCOUNT, {"AWS_CONFIG_FILE": "/x"}, root,
                                   runner=fake, emit=out.append, settings={}, dry_run=True)
            self.assertEqual(rc, 0)
            self.assertEqual(fake.calls, [])
            self.assertTrue(any("sumak/prod/api-gateway@" in l for l in out))


if __name__ == "__main__":
    unittest.main()
