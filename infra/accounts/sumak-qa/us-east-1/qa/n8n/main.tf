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
