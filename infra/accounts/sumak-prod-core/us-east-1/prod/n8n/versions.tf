terraform {
  required_version = ">= 1.10.0, < 2.0.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  backend "s3" {
    bucket       = "sumak-prod-tfstate-369879349549-us-east-1"
    key          = "us-east-1/prod/n8n/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-prod-core"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "PROD"
      ManagedBy   = "Terraform"
      Project     = "sumak"
      Component   = "n8n"
    }
  }
}
