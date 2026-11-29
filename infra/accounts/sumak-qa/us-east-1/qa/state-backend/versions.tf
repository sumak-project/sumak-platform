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

  # Bootstrap root: remote backend lives in the bucket this root creates.
  # First apply this root with `terraform init -backend=false` (local state),
  # then re-init other roots against the created QA bucket. No DEV state.
  backend "s3" {
    bucket       = "sumak-qa-tfstate-043043557437-us-east-1"
    key          = "us-east-1/qa/state-backend/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-qa"
    encrypt      = true
    use_lockfile = true
  }
}
