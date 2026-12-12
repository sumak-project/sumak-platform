provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr"
    }
  }
}

module "identity_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/identity-svc"

  tags = {
    Artifact    = "identity-svc"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "config_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/config-svc"

  tags = {
    Artifact    = "config-svc"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "notification_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/notification-svc"

  tags = {
    Artifact    = "notification-svc"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "citizen_profile_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/citizen-profile-svc"

  tags = {
    Artifact    = "citizen-profile-svc"
    Environment = "prod"
    Project     = "SUMAK"
  }
}
