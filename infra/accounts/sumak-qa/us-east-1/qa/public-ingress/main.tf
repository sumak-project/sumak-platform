provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "public-ingress"
    }
  }
}

data "terraform_remote_state" "network" {
  backend = "s3"
  config = {
    bucket       = "sumak-qa-tfstate-043043557437-us-east-1"
    key          = "us-east-1/qa/network/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-qa"
    encrypt      = true
    use_lockfile = true
  }
}

locals {
  # Logical zone key of the network stack; physically us-east-1a in this account.
  # The proxy nodeSelector in infra/k8s/qa/public-ingress.yaml must match it.
  zone_key = "us-east-1c"
  subnets  = data.terraform_remote_state.network.outputs.subnet_ids_by_tier
}

data "aws_route_table" "application" {
  subnet_id = local.subnets.application[local.zone_key]
}

data "aws_eks_cluster" "this" {
  name = "sumak-qa"
}

data "aws_eks_node_group" "general" {
  cluster_name    = "sumak-qa"
  node_group_name = "sumak-qa-general"
}

# Reserved address created outside Terraform. Never release it.
import {
  to = aws_eip.ingress
  id = "eipalloc-0742f9bcafc82af25"
}

resource "aws_eip" "ingress" {
  domain = "vpc"

  tags = {
    Environment = "qa"
    Name        = "sumak-qa-ingress-eip"
    Project     = "sumak"
  }

  lifecycle {
    prevent_destroy = true
    # The association is owned by the load balancer.
    ignore_changes = [network_interface, associate_with_private_ip]
  }
}

module "public_ingress" {
  source = "../../../../../modules/public-ingress"

  name                       = "sumak-qa-ingress"
  vpc_id                     = data.terraform_remote_state.network.outputs.vpc_id
  public_subnet_id           = local.subnets.public[local.zone_key]
  application_route_table_id = data.aws_route_table.application.route_table_id
  eip_allocation_id          = aws_eip.ingress.allocation_id
  node_security_group_id     = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  autoscaling_group_name     = data.aws_eks_node_group.general.resources[0].autoscaling_groups[0].name

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
    Tier        = "public-ingress"
  }
}

output "load_balancer_dns_name" {
  value = module.public_ingress.load_balancer_dns_name
}

output "nat_public_ip" {
  value = module.public_ingress.nat_public_ip
}
