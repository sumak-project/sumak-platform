provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr-platform"
    }
  }
}

module "keycloak_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/keycloak"

  tags = {
    Artifact    = "keycloak"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "kafka_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/kafka"

  tags = {
    Artifact    = "kafka"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "caddy_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/caddy"

  tags = {
    Artifact    = "caddy"
    Environment = "qa"
    Project     = "SUMAK"
  }
}
