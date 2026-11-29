# QA-only ECR repositories for the two services. Per-account, per-environment
# repositories; no DEV cross-account image copying; LabRole read-only. No DEV ARN.
provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr"
    }
  }
}

module "identity_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/identity-svc"

  tags = {
    Artifact    = "identity-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "config_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/config-svc"

  tags = {
    Artifact    = "config-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}
