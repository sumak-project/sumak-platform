terraform {
  required_version = ">= 1.10.0, < 2.0.0"
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
  backend "s3" {
    bucket       = "sumak-qa-tfstate-183172833766-us-east-1"
    key          = "us-east-1/qa/n8n/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-qa"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["183172833766"]
  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "sumak"
      Component   = "n8n"
    }
  }
}
