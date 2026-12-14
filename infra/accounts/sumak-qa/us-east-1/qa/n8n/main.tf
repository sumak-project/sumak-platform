variable "n8n_image_digests" {
  description = "Set by ./sumak from .sumak/digests-qa.json."
  type        = map(string)
  default     = {}
}

variable "vpc_id" {
  description = "Environment VPC (network root output); set by ./sumak."
  type        = string
}

variable "subnet_id" {
  description = "Public subnet of that VPC (network root output); set by ./sumak."
  type        = string
}

module "n8n" {
  source = "../../../../../modules/n8n-host"

  environment      = "QA"
  name_prefix      = "sumak-qa-n8n"
  activate_service = true
  image_digests    = var.n8n_image_digests
  vpc_id           = var.vpc_id
  subnet_id        = var.subnet_id

  private_egress = [{
    description       = "Signed Telegram link completion to notification-svc."
    port              = 8081
    security_group_id = module.telegram_link.security_group_id
  }]
}

# "Connect with Telegram" (SCRUM-305): private path from the host to notification-svc; never public.
data "aws_eks_cluster" "this" {
  name = "sumak-qa"
}

data "aws_eks_node_group" "general" {
  cluster_name    = "sumak-qa"
  node_group_name = "sumak-qa-general"
}

module "telegram_link" {
  source = "../../../../../modules/n8n-link-path"

  name                     = "sumak-qa"
  vpc_id                   = var.vpc_id
  subnet_ids               = data.aws_eks_node_group.general.subnet_ids
  client_security_group_id = module.n8n.security_group_id
  node_security_group_id   = data.aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  autoscaling_group_name   = data.aws_eks_node_group.general.resources[0].autoscaling_groups[0].name
}

# Read by the host at start and by `sumak deploy`; its presence enables the link completion.
resource "aws_ssm_parameter" "telegram_link_url" {
  name  = "/sumak/qa/n8n/telegram-link-url"
  type  = "String"
  value = module.telegram_link.url
}

# The bastion root owns the endpoints. Private DNS also directs the n8n agent there.
data "aws_security_group" "ssm_endpoints" {
  vpc_id = var.vpc_id
  name   = "sumak-qa-ssm-endpoints"
}

resource "aws_vpc_security_group_ingress_rule" "ssm_from_n8n" {
  security_group_id            = data.aws_security_group.ssm_endpoints.id
  referenced_security_group_id = module.n8n.security_group_id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  description                  = "Allow the QA n8n agent to reach private SSM endpoints."
}

output "webhook_url" {
  value = module.n8n.webhook_url
}

output "instance_id" {
  value = module.n8n.instance_id
}

output "bootstrap_script" {
  value = module.n8n.bootstrap_script
}

# The application subnets have no internet egress (no NAT). Inside the VPC the public webhook name resolves to the
# private address, so the services keep verifying the same public certificate.
resource "aws_route53_zone" "webhook" {
  name    = "${module.n8n.public_ip}.sslip.io"
  comment = "Private resolution of the qa n8n webhook host."

  vpc {
    vpc_id = var.vpc_id
  }
}

resource "aws_route53_record" "webhook" {
  zone_id = aws_route53_zone.webhook.zone_id
  name    = aws_route53_zone.webhook.name
  type    = "A"
  ttl     = 60
  records = [module.n8n.private_ip]
}
