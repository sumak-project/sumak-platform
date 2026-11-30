provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-prod-core"
  allowed_account_ids = ["369879349549"]

  default_tags {
    tags = {
      Environment = "prod"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "alb"
    }
  }
}

data "terraform_remote_state" "network_boundaries" {
  backend = "s3"
  config = {
    bucket       = "sumak-prod-tfstate-369879349549-us-east-1"
    key          = "us-east-1/prod/network-boundaries/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-prod-core"
    encrypt      = true
    use_lockfile = true
  }
}

data "aws_eks_cluster" "this" {
  name = "sumak-prod"
}

data "aws_eks_node_group" "general" {
  cluster_name    = "sumak-prod"
  node_group_name = "sumak-prod-general"
}

module "alb" {
  source = "../../../../../modules/alb"

  name                   = "sumak-prod"
  vpc_id                 = data.terraform_remote_state.network_boundaries.outputs.network_vpc_id
  subnet_ids             = values(data.terraform_remote_state.network_boundaries.outputs.network_subnet_ids_by_tier["public"])
  node_security_group_id = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  autoscaling_group_name = data.aws_eks_node_group.general.resources[0].autoscaling_groups[0].name

  # Proposed: PROD has no api-gateway values yet. They must declare this port.
  node_port = 30445

  certificate_arn         = var.certificate_arn
  operator_ingress_cidrs  = var.operator_ingress_cidrs
  origin_pull_trust_store = var.origin_pull_trust_store

  tags = {
    Environment = "prod"
    Project     = "SUMAK"
    Tier        = "ingress"
  }
}
