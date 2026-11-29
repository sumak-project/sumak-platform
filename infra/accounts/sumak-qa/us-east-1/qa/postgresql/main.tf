# QA-only private PostgreSQL for identity-svc and config-svc. Mirrors the
# working DEV postgresql root in infra/modules. Private, encrypted, forced TLS,
# not publicly accessible; Learner Lab RDS at most db.t3.medium. No DEV ARN,
# state, network, secret, or data; secrets are created empty and populated
# through the authorized QA bootstrap procedure.
provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "private-postgresql"
    }
  }
}

module "private_postgresql" {
  source = "../../../../../modules/private-postgresql-capacity"

  name               = "rds-core-qa"
  vpc_id             = var.vpc_id
  private_subnet_ids = var.private_data_subnet_ids
  owner_security_group_ids = {
    identity = var.identity_service_security_group_id
    config   = var.config_service_security_group_id
  }

  # Learner Lab RDS ceiling is "at most medium"; minimal QA uses db.t3.medium.
  instance_class    = var.instance_class
  allocated_storage = var.allocated_storage

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
    Scope       = "identity-config"
  }
}
