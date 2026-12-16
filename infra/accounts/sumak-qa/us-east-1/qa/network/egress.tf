# Opt-in Internet egress for the private application subnets (SCRUM-306). Off by default: it has a fixed cost and
# lets every application pod reach the Internet, so enabling it is an explicit approval. notification-svc needs it
# to call Firebase Cloud Messaging; put `application_egress_enabled = true` in this root's untracked operator.auto.tfvars.
# One NAT gateway in one availability zone: enough for the academic QA simulation, not highly available.
variable "application_egress_enabled" {
  description = "Create a NAT gateway and default route for the application subnets."
  type        = bool
  default     = false
}

locals {
  application_subnet_ids = var.application_egress_enabled ? module.qa_vpc.subnet_ids_by_tier["application"] : {}
}

resource "aws_eip" "application_egress" {
  count  = var.application_egress_enabled ? 1 : 0
  domain = "vpc"
}

resource "aws_nat_gateway" "application_egress" {
  count         = var.application_egress_enabled ? 1 : 0
  allocation_id = aws_eip.application_egress[0].id
  subnet_id     = sort(values(module.qa_vpc.subnet_ids_by_tier["public"]))[0]

  tags = {
    Name = "sumak-qa-application-egress"
  }
}

data "aws_route_table" "application" {
  for_each = local.application_subnet_ids

  subnet_id = each.value

  # Wait for the route table associations created by the module; otherwise a fresh apply reads before they exist.
  depends_on = [module.qa_vpc]
}

resource "aws_route" "application_egress" {
  for_each = local.application_subnet_ids

  route_table_id         = data.aws_route_table.application[each.key].id
  destination_cidr_block = "0.0.0.0/0"
  nat_gateway_id         = aws_nat_gateway.application_egress[0].id
}
