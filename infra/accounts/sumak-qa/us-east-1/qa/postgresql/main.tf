provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["868979453998"]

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
    # citizen-profile-svc and notification-svc pods use the same cluster security group.
    citizen      = var.identity_service_security_group_id
    notification = var.identity_service_security_group_id
  }
  # incident and geo pods use that same group, so they need no extra ingress rule.
  # QA is torn down and rebuilt by name; a recovery window would block the next rebuild (SCRUM-354).
  secret_recovery_window_in_days = 0
  secret_owners                  = ["identity", "config", "citizen", "notification", "incident", "geo", "works", "budget", "media", "registry", "vote-eligibility", "ballot", "vote-tally"]

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
    Scope       = "identity-config-citizen-notification-incident-geo-works-budget-media-registry-vote-eligibility-ballot-vote-tally"
  }
}
