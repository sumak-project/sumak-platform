provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "network"
    }
  }
}

module "prod_vpc" {
  source = "../../../../../modules/vpc"

  name     = "sumak-prod"
  vpc_cidr = "10.30.0.0/16"

  availability_zones = {
    us-east-1a = {
      zone_id          = "use1-az4"
      public_cidr      = "10.30.0.0/20"
      application_cidr = "10.30.64.0/20"
      data_cidr        = "10.30.128.0/20"
    }
    us-east-1b = {
      zone_id          = "use1-az6"
      public_cidr      = "10.30.16.0/20"
      application_cidr = "10.30.80.0/20"
      data_cidr        = "10.30.144.0/20"
    }
    us-east-1c = {
      zone_id          = "use1-az1"
      public_cidr      = "10.30.32.0/20"
      application_cidr = "10.30.96.0/20"
      data_cidr        = "10.30.160.0/20"
    }
  }

  tags = {
    Environment = "prod"
    Project     = "SUMAK"
  }
}
