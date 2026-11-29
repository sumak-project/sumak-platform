provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "network"
    }
  }
}

module "qa_vpc" {
  source = "../../../../../modules/vpc"

  name     = "sumak-qa"
  vpc_cidr = "10.20.0.0/16"

  availability_zones = {
    us-east-1a = {
      zone_id          = "use1-az2"
      public_cidr      = "10.20.0.0/20"
      application_cidr = "10.20.64.0/20"
      data_cidr        = "10.20.128.0/20"
    }
    us-east-1b = {
      zone_id          = "use1-az4"
      public_cidr      = "10.20.16.0/20"
      application_cidr = "10.20.80.0/20"
      data_cidr        = "10.20.144.0/20"
    }
    us-east-1c = {
      zone_id          = "use1-az6"
      public_cidr      = "10.20.32.0/20"
      application_cidr = "10.20.96.0/20"
      data_cidr        = "10.20.160.0/20"
    }
  }

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
  }
}
