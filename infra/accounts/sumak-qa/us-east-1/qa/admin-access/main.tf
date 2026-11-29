# QA-only admin access. Mirrors the working DEV admin-access root. Only the two
# explicit bastion <-> private EKS API 443 rules; nothing is exposed publicly.
provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "admin-access"
    }
  }
}

data "aws_eks_cluster" "this" {
  name = "sumak-qa"
}

data "aws_security_group" "bastion" {
  name   = "sumak-qa-bastion"
  vpc_id = data.aws_eks_cluster.this.vpc_config[0].vpc_id
}

# The EKS API endpoint is private only. These two rules let an operator reach it
# through SSM port forwarding on the bastion; nothing is exposed publicly.
resource "aws_vpc_security_group_ingress_rule" "api_from_bastion" {
  security_group_id            = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  referenced_security_group_id = data.aws_security_group.bastion.id
  description                  = "Private EKS API from the SSM bastion."
  from_port                    = 443
  to_port                      = 443
  ip_protocol                  = "tcp"
}

resource "aws_vpc_security_group_egress_rule" "bastion_to_api" {
  security_group_id            = data.aws_security_group.bastion.id
  referenced_security_group_id = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  description                  = "SSM bastion to the private EKS API."
  from_port                    = 443
  to_port                      = 443
  ip_protocol                  = "tcp"
}
