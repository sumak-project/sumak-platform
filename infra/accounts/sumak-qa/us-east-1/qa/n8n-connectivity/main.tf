# Private path from the QA application subnets to the shared non-production n8n
# instance, which hosts the DEV and QA workflows (SCRUM-154 scoped exception). The
# application subnets have no internet egress.

locals {
  tags = {
    Environment = "qa"
    ManagedBy   = "Terraform"
    Project     = "SUMAK"
    Stack       = "n8n-connectivity"
  }
}

provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = local.tags
  }
}

provider "aws" {
  alias               = "integration"
  region              = "us-east-1"
  profile             = "sumak-dev-integration"
  allowed_account_ids = ["772355916718"]

  default_tags {
    tags = local.tags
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

data "aws_subnet" "application" {
  for_each = data.terraform_remote_state.network.outputs.subnet_ids_by_tier["application"]

  id = each.value
}

data "aws_route_table" "application" {
  for_each = data.terraform_remote_state.network.outputs.subnet_ids_by_tier["application"]

  subnet_id = each.value
}

data "aws_instance" "n8n" {
  provider = aws.integration

  filter {
    name   = "tag:Name"
    values = [var.n8n_instance_name]
  }

  filter {
    name   = "instance-state-name"
    values = ["running"]
  }
}

data "aws_subnet" "n8n" {
  provider = aws.integration

  id = data.aws_instance.n8n.subnet_id
}

data "aws_route_table" "n8n" {
  provider = aws.integration

  # The n8n instance uses a default subnet, which follows the VPC main route table.
  vpc_id = data.aws_subnet.n8n.vpc_id

  filter {
    name   = "association.main"
    values = ["true"]
  }
}

resource "aws_vpc_peering_connection" "n8n" {
  vpc_id        = data.terraform_remote_state.network.outputs.vpc_id
  peer_vpc_id   = data.aws_subnet.n8n.vpc_id
  peer_owner_id = "772355916718"

  tags = {
    Name = "sumak-qa-to-n8n"
  }
}

resource "aws_vpc_peering_connection_accepter" "n8n" {
  provider = aws.integration

  vpc_peering_connection_id = aws_vpc_peering_connection.n8n.id
  auto_accept               = true

  tags = {
    Name = "sumak-qa-to-n8n"
  }
}

# Only the n8n private address is routed, not the whole peer VPC.
resource "aws_route" "to_n8n" {
  for_each = data.aws_route_table.application

  route_table_id            = each.value.id
  destination_cidr_block    = "${data.aws_instance.n8n.private_ip}/32"
  vpc_peering_connection_id = aws_vpc_peering_connection_accepter.n8n.id
}

resource "aws_route" "from_n8n" {
  provider = aws.integration
  for_each = data.aws_subnet.application

  route_table_id            = data.aws_route_table.n8n.id
  destination_cidr_block    = each.value.cidr_block
  vpc_peering_connection_id = aws_vpc_peering_connection_accepter.n8n.id
}

# Inside the QA VPC the public webhook host name resolves to the private address, so
# the sender keeps verifying the same public certificate.
resource "aws_route53_zone" "n8n" {
  name    = var.webhook_host
  comment = "Private resolution of the n8n webhook host inside QA."

  vpc {
    vpc_id = data.terraform_remote_state.network.outputs.vpc_id
  }
}

resource "aws_route53_record" "n8n" {
  zone_id = aws_route53_zone.n8n.zone_id
  name    = var.webhook_host
  type    = "A"
  ttl     = 60
  records = [data.aws_instance.n8n.private_ip]
}
