provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["772355916718"]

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
  secret_owners                  = ["identity", "config", "citizen", "notification", "incident", "geo", "works", "budget", "media", "registry", "vote-eligibility", "ballot", "vote-tally", "engagement"]

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
    Scope       = "identity-config-citizen-notification-incident-geo-works-budget-media-registry-vote-eligibility-ballot-vote-tally-engagement"
  }
}

# registry-svc HMAC pepper (SCRUM-418, ADR-0025): a Secrets Manager secret the service reads through its HmacKeyProvider port
# (KMS HMAC can replace it later without a service change). The value is generated once by the AWS random generator and
# never rotated by a re-apply (ignore_changes); it is sensitive and lives only in the encrypted state and the secret.
# QA is rebuilt by name, so no recovery window (SCRUM-354).
data "aws_secretsmanager_random_password" "registry_pepper" {
  password_length     = 48
  exclude_punctuation = true
}

resource "aws_secretsmanager_secret" "registry_pepper" {
  name                    = "sumak/qa/registry/pepper"
  description             = "registry-svc HMAC pepper (JSON key_id and pepper); never printed or logged."
  recovery_window_in_days = 0

  tags = {
    Artifact    = "registry-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

resource "aws_secretsmanager_secret_version" "registry_pepper" {
  secret_id = aws_secretsmanager_secret.registry_pepper.id
  secret_string = jsonencode({
    key_id = "qa-1"
    pepper = data.aws_secretsmanager_random_password.registry_pepper.random_password
  })

  lifecycle {
    ignore_changes = [secret_string]
  }
}
