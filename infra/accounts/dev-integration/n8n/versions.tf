terraform {
  required_version = ">= 1.10.0, < 2.0.0"

  backend "s3" {
    bucket       = "sumak-dev-integration-tfstate-772355916718-us-east-1"
    key          = "us-east-1/dev-integration/n8n/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-dev-integration"
    encrypt      = true
    use_lockfile = true
  }

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-dev-integration"
  allowed_account_ids = ["772355916718"]

  default_tags {
    tags = {
      Environment = "DEV"
      ManagedBy   = "Terraform"
      Project     = "sumak"
      Component   = "n8n"
    }
  }
}
