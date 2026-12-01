provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-dev"
  allowed_account_ids = [var.account_id]

  default_tags {
    tags = {
      Environment = "dev"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr-platform"
    }
  }
}

module "keycloak_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/dev/keycloak"

  tags = {
    Artifact    = "keycloak"
    Environment = "dev"
    Project     = "SUMAK"
  }
}

module "kafka_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/dev/kafka"

  tags = {
    Artifact    = "kafka"
    Environment = "dev"
    Project     = "SUMAK"
  }
}

module "api_gateway_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/dev/api-gateway"

  tags = {
    Artifact    = "api-gateway"
    Environment = "dev"
    Project     = "SUMAK"
  }
}

module "bff_admin_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/dev/bff-admin"

  tags = {
    Artifact    = "bff-admin"
    Environment = "dev"
    Project     = "SUMAK"
  }
}
