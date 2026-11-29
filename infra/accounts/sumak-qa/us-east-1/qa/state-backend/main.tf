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

  bucket_name = "sumak-qa-tfstate-043043557437-us-east-1"

  tags = {
    DataClassification = "InfrastructureState"
    Environment        = "qa"
    ManagedBy          = "Terraform"
    Project            = "SUMAK"
    Stack              = "state-backend"
  }
}

