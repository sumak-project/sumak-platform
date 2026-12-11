provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr-platform"
    }
  }
}

module "keycloak_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/keycloak"

  tags = {
    Artifact    = "keycloak"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "kafka_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/kafka"

  tags = {
    Artifact    = "kafka"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "api_gateway_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/api-gateway"

  tags = {
    Artifact    = "api-gateway"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "bff_admin_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/bff-admin"

  tags = {
    Artifact    = "bff-admin"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "notification_svc_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/notification-svc"

  tags = {
    Artifact    = "notification-svc"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "citizen_profile_svc_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/citizen-profile-svc"

  tags = {
    Artifact    = "citizen-profile-svc"
    Environment = "prod"
    Project     = "SUMAK"
  }
}
