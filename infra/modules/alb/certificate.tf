# HTTPS certificate. A supplied ACM ARN wins and creates nothing here. Otherwise an
# empty account gets a throwaway self-signed certificate (SCRUM-286): browsers warn
# until a real certificate ARN is supplied. The generated private key is held in
# Terraform state (encrypted S3 backend); it is a disposable, non-trusted key and
# is never an output. Never use this path for a trusted production hostname.
locals {
  use_supplied_certificate = try(length(var.certificate_arn) > 0, false)
  generate_certificate     = local.use_supplied_certificate ? 0 : 1
  certificate_source       = local.use_supplied_certificate ? "supplied" : "self_signed"
  listener_certificate_arn = local.use_supplied_certificate ? var.certificate_arn : aws_acm_certificate.self_signed[0].arn
}

resource "tls_private_key" "self_signed" {
  count = local.generate_certificate

  algorithm = "RSA"
  rsa_bits  = 2048
}

resource "tls_self_signed_cert" "self_signed" {
  count = local.generate_certificate

  private_key_pem       = tls_private_key.self_signed[0].private_key_pem
  validity_period_hours = var.self_signed_validity_hours
  early_renewal_hours   = 720
  dns_names             = distinct(concat(["${var.name}.sumak.test"], var.additional_dns_names))

  subject {
    common_name  = "${var.name}.sumak.test"
    organization = "SUMAK"
  }

  allowed_uses = ["key_encipherment", "digital_signature", "server_auth"]
}

resource "aws_acm_certificate" "self_signed" {
  count = local.generate_certificate

  private_key      = tls_private_key.self_signed[0].private_key_pem
  certificate_body = tls_self_signed_cert.self_signed[0].cert_pem

  tags = merge(local.common_tags, { Name = "${var.name}-entry-self-signed" })

  lifecycle {
    create_before_destroy = true
  }
}
