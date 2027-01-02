provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["868979453998"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "alb"
    }
  }
}

data "terraform_remote_state" "network_boundaries" {
  backend = "s3"
  config = {
    bucket       = "sumak-qa-tfstate-868979453998-us-east-1"
    key          = "us-east-1/qa/network-boundaries/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-qa"
    encrypt      = true
    use_lockfile = true
  }
}

data "aws_eks_cluster" "this" {
  name = "sumak-qa"
}

data "aws_eks_node_group" "general" {
  cluster_name    = "sumak-qa"
  node_group_name = "sumak-qa-general"
}

module "alb" {
  source = "../../../../../modules/alb"

  name                   = "sumak-qa"
  vpc_id                 = data.terraform_remote_state.network_boundaries.outputs.network_vpc_id
  subnet_ids             = values(data.terraform_remote_state.network_boundaries.outputs.network_subnet_ids_by_tier["public"])
  node_security_group_id = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  autoscaling_group_name = data.aws_eks_node_group.general.resources[0].autoscaling_groups[0].name

  # Must match service.nodePort in config/qa/api-gateway-values.yaml.
  node_port = 30444

  # The instructor's hostname is a DNS-only CNAME (ADR-0007 amendment).
  public_ingress = true

  certificate_arn         = var.certificate_arn
  additional_dns_names    = var.additional_dns_names
  operator_ingress_cidrs  = var.operator_ingress_cidrs
  origin_pull_trust_store = var.origin_pull_trust_store

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
    Tier        = "ingress"
  }
}
