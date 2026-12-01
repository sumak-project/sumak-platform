# Private path from the DEV application subnets to the DEV n8n webhook. Both accounts
# belong to the DEV environment. The application subnets have no internet egress.

locals {
  tags = {
    Environment = "dev"
    ManagedBy   = "Terraform"
    Project     = "SUMAK"
    Stack       = "n8n-connectivity"
  }
}

provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-dev"
  allowed_account_ids = [var.account_id]

  default_tags {
    tags = local.tags
  }
}

provider "aws" {
  alias               = "integration"
  region              = "us-east-1"
  profile             = "sumak-dev-integration"
  allowed_account_ids = [var.integration_account_id]

  default_tags {
    tags = local.tags
  }
}

data "terraform_remote_state" "network" {
  backend = "s3"
  config = {
    bucket       = "sumak-dev-tfstate-${var.account_id}-us-east-1"
    key          = "us-east-1/dev/network/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-dev"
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
  peer_owner_id = var.integration_account_id

  tags = {
    Name = "sumak-dev-to-n8n"
  }
}

resource "aws_vpc_peering_connection_accepter" "n8n" {
  provider = aws.integration

  vpc_peering_connection_id = aws_vpc_peering_connection.n8n.id
  auto_accept               = true

  tags = {
    Name = "sumak-dev-to-n8n"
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

# Inside the DEV VPC the public webhook host name resolves to the private address, so
# the sender keeps verifying the same public certificate.
resource "aws_route53_zone" "n8n" {
  name    = var.webhook_host
  comment = "Private resolution of the DEV n8n webhook host."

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
