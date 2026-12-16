"""Static checks for the bounded PROD PostgreSQL ownership boundary."""
from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
PROD_ROOT = ROOT / "infra/accounts/sumak-prod-core/us-east-1/prod/postgresql"
MODULE = ROOT / "infra/modules/private-postgresql-capacity"


class ProdPostgresqlOwnershipTests(unittest.TestCase):
    def test_three_owners_share_existing_eks_security_group(self):
        main = (PROD_ROOT / "main.tf").read_text()
        self.assertIn('secret_owners      = ["identity", "config", "citizen"]', main)
        self.assertIn("identity = var.identity_service_security_group_id", main)
        self.assertIn("config   = var.config_service_security_group_id", main)
        self.assertIn("citizen  = var.identity_service_security_group_id", main)
        self.assertNotIn("citizen_service_security_group_id", main)

    def test_shared_security_group_is_deduplicated_without_new_ingress(self):
        module_main = (MODULE / "main.tf").read_text()
        self.assertIn("owners_by_security_group = {", module_main)
        self.assertIn("for owner, id in var.owner_security_group_ids : id => owner...", module_main)
        self.assertIn("for id, owners in local.owners_by_security_group", module_main)
        self.assertIn("for_each = local.owner_ingress", module_main)
        self.assertEqual(module_main.count('resource "aws_vpc_security_group_ingress_rule"'), 1)


if __name__ == "__main__":
    unittest.main()
