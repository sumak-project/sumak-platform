terraform {
  required_version = ">= 1.10.0, < 2.0.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    awscc = {
      source  = "hashicorp/awscc"
      version = "~> 1.0"
    }
  }

  backend "s3" {
    bucket       = "sumak-prod-tfstate-369879349549-us-east-1"
    key          = "us-east-1/prod/state-backend/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-prod-core"
    encrypt      = true
    use_lockfile = true
  }
}
