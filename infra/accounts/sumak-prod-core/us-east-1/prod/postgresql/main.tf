provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "private-postgresql"
    }
  }
}

module "private_postgresql" {
  source = "../../../../../modules/private-postgresql-capacity"

  name               = "rds-core-prod"
  vpc_id             = var.vpc_id
  private_subnet_ids = var.private_data_subnet_ids
  secret_owners      = ["identity", "config", "citizen"]

  # PROD differs from QA (see infra/runbooks/qa-vs-prod-justificacion.md): standby in a second AZ and a week of backups.
  multi_az                = true
  backup_retention_period = 7
  owner_security_group_ids = {
    identity = var.identity_service_security_group_id
    config   = var.config_service_security_group_id
    citizen  = var.identity_service_security_group_id
  }

  tags = {
    Environment = "prod"
    Project     = "SUMAK"
    Scope       = "identity-config-citizen"
  }
}
