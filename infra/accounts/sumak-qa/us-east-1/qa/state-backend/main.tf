# QA-only Terraform state backend bootstrap. Apply first; nothing is shared with DEV.
# Learner Lab: LabRole only; no invented IAM resources. No DEV ARN, state, or secret.
provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "state-backend"
    }
  }
}

provider "awscc" {
  region  = "us-east-1"
  profile = "sumak-qa"
}

module "state_backend" {
  source = "../../../../../modules/terraform-state-backend"

  # Own QA bucket in the QA account only; no DEV or shared-services bucket.
  bucket_name = "sumak-qa-tfstate-043043557437-us-east-1"

  tags = {
    DataClassification = "InfrastructureState"
    Environment        = "qa"
    ManagedBy          = "Terraform"
    Project            = "SUMAK"
    Stack              = "state-backend"
  }
}
