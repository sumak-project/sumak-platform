provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]
  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "network-boundaries"
    }
  }
}

data "terraform_remote_state" "network" {
  backend = "s3"
  config = {
    bucket       = "sumak-prod-tfstate-369879349549-us-east-1"
    key          = "us-east-1/prod/network/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-prod-core"
    encrypt      = true
    use_lockfile = true
  }
}

module "network_security_groups" {
  source = "../../../../../modules/network-security-groups"

  name_prefix                = "sumak-prod"
  vpc_id                     = data.terraform_remote_state.network.outputs.vpc_id
  allowed_ingress_ipv4_cidrs = var.allowed_ingress_ipv4_cidrs
  allowed_ingress_ipv6_cidrs = var.allowed_ingress_ipv6_cidrs
  alb_listener_port          = var.alb_listener_port
  gateway_port               = var.gateway_port
  bff_port                   = var.bff_port
  services                   = var.services
  brokers                    = var.brokers
  management_endpoints       = var.management_endpoints

  tags = {
    Environment = "prod"
    Project     = "SUMAK"
  }
}
