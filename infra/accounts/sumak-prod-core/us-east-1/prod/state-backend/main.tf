provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "state-backend"
    }
  }
}

provider "awscc" {
  region  = "us-east-1"
  profile = "sumak-prod-core"
}

module "state_backend" {
  source = "../../../../../modules/terraform-state-backend"

  bucket_name = "sumak-prod-tfstate-369879349549-us-east-1"

  tags = {
    DataClassification = "InfrastructureState"
    Environment        = "prod"
    ManagedBy          = "Terraform"
    Project            = "SUMAK"
    Stack              = "state-backend"
  }
}

