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

module "rabbitmq_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/rabbitmq"

  tags = {
    Artifact    = "rabbitmq"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "n8n_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/n8n"

  tags = {
    Artifact    = "n8n"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "n8n_postgres_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/n8n-postgres"

  tags = {
    Artifact    = "n8n-postgres"
    Environment = "prod"
    Project     = "SUMAK"
  }
}

module "n8n_nginx_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/prod/n8n-nginx"

  tags = {
    Artifact    = "n8n-nginx"
    Environment = "prod"
    Project     = "SUMAK"
  }
}
