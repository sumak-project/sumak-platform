provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["183172833766"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr-platform"
    }
  }
}

module "otel_collector_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/otel-collector"

  tags = {
    Artifact    = "otel-collector"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

resource "aws_cloudwatch_log_group" "otel" {
  for_each          = toset(["logs", "emf"])
  name              = "/sumak/qa/otel/${each.key}"
  retention_in_days = 7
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

module "api_gateway_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/api-gateway"

  tags = {
    Artifact    = "api-gateway"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "bff_admin_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/bff-admin"

  tags = {
    Artifact    = "bff-admin"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "rabbitmq_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/rabbitmq"

  tags = {
    Artifact    = "rabbitmq"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "n8n_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/n8n"

  tags = {
    Artifact    = "n8n"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "n8n_postgres_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/n8n-postgres"

  tags = {
    Artifact    = "n8n-postgres"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "n8n_nginx_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/n8n-nginx"

  tags = {
    Artifact    = "n8n-nginx"
    Environment = "qa"
    Project     = "SUMAK"
  }
}
