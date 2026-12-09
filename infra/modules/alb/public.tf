# Public entry for a DNS-only hostname (ADR-0007 amendment, 2026-11-30): clients
# connect straight to the ALB, behind AWS WAF and the gateway route allowlist.
# Port 80 only redirects to HTTPS; scripts/security/entry_certificate_acme.sh adds
# a temporary rule there to answer the ACME HTTP-01 challenge.
#trivy:ignore:AVD-AWS-0107
resource "aws_vpc_security_group_ingress_rule" "public_https" {
  count = var.public_ingress ? 1 : 0

  security_group_id = aws_security_group.alb.id
  description       = "HTTPS from any client (DNS-only public hostname)."
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443

  tags = local.common_tags
}

#trivy:ignore:AVD-AWS-0107
resource "aws_vpc_security_group_ingress_rule" "public_http" {
  count = var.public_ingress ? 1 : 0

  security_group_id = aws_security_group.alb.id
  description       = "HTTP for the HTTPS redirect and certificate validation."
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 80
  to_port           = 80

  tags = local.common_tags
}

resource "aws_lb_listener" "http_redirect" {
  count = var.public_ingress ? 1 : 0

  load_balancer_arn = aws_lb.this.arn
  port              = 80
  protocol          = "HTTP"

  default_action {
    type = "redirect"

    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }

  tags = local.common_tags

  depends_on = [aws_wafv2_web_acl_association.this]
}
