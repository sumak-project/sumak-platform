# Public entry: ALB with AWS WAF in front of the api-gateway NodePort on the
# private worker nodes. A real certificate is imported into ACM outside Terraform
# (so no private key reaches the state) and passed as certificate_arn; without it
# certificate.tf generates a self-signed one.
locals {
  common_tags = merge(var.tags, {
    ManagedBy = "Terraform"
  })
}

resource "aws_security_group" "alb" {
  name        = "${var.name}-entry-alb"
  description = "Public entry load balancer; forwards only to the gateway NodePort."
  vpc_id      = var.vpc_id

  tags = merge(local.common_tags, { Name = "${var.name}-entry-alb" })
}

resource "aws_vpc_security_group_ingress_rule" "cloudflare_https" {
  for_each = toset(local.cloudflare_ipv4_cidrs)

  security_group_id = aws_security_group.alb.id
  description       = "HTTPS from a published Cloudflare range."
  cidr_ipv4         = each.value
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443

  tags = local.common_tags
}

resource "aws_vpc_security_group_ingress_rule" "operator_https" {
  for_each = var.operator_ingress_cidrs

  security_group_id = aws_security_group.alb.id
  description       = "HTTPS from an operator address for direct verification."
  cidr_ipv4         = each.value
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443

  tags = local.common_tags
}

resource "aws_vpc_security_group_egress_rule" "alb_to_nodes" {
  security_group_id            = aws_security_group.alb.id
  description                  = "Traffic and health checks to the gateway NodePort."
  referenced_security_group_id = var.node_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = var.node_port
  to_port                      = var.node_port

  tags = local.common_tags
}

resource "aws_vpc_security_group_ingress_rule" "nodes_from_alb" {
  security_group_id            = var.node_security_group_id
  description                  = "Gateway NodePort from the entry load balancer only."
  referenced_security_group_id = aws_security_group.alb.id
  ip_protocol                  = "tcp"
  from_port                    = var.node_port
  to_port                      = var.node_port

  tags = local.common_tags
}

# Reviewed public ingress entry balancer: AWS-0053 is waived per resource
# (ADR-0007). Ingress is limited to Cloudflare and operator ranges behind AWS WAF.
#trivy:ignore:AVD-AWS-0053
resource "aws_lb" "this" {
  name               = var.name
  internal           = false
  load_balancer_type = "application"
  security_groups    = [aws_security_group.alb.id]
  subnets            = var.subnet_ids
  idle_timeout       = var.idle_timeout

  enable_deletion_protection = true
  drop_invalid_header_fields = true

  tags = local.common_tags
}

# The load balancer encrypts to the targets but does not verify their
# certificate; the gateway certificate is self-signed.
resource "aws_lb_target_group" "gateway" {
  name                 = "${var.name}-gateway"
  port                 = var.node_port
  protocol             = "HTTPS"
  vpc_id               = var.vpc_id
  target_type          = "instance"
  deregistration_delay = var.deregistration_delay

  health_check {
    enabled             = true
    path                = var.health_check_path
    port                = "traffic-port"
    protocol            = "HTTPS"
    interval            = var.health_check_interval
    healthy_threshold   = 2
    unhealthy_threshold = 3
    matcher             = "200"
  }

  tags = local.common_tags
}

resource "aws_autoscaling_attachment" "nodes" {
  autoscaling_group_name = var.autoscaling_group_name
  lb_target_group_arn    = aws_lb_target_group.gateway.arn
}

# Cloudflare Authenticated Origin Pulls. Disabled until the zone owner enables it;
# once enabled, direct operator requests without a client certificate fail.
resource "aws_lb_trust_store" "origin_pull" {
  count = var.origin_pull_trust_store == null ? 0 : 1

  name                             = "${var.name}-origin-pull"
  ca_certificates_bundle_s3_bucket = var.origin_pull_trust_store.bucket
  ca_certificates_bundle_s3_key    = var.origin_pull_trust_store.key

  tags = local.common_tags
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.this.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = local.listener_certificate_arn

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.gateway.arn
  }

  dynamic "mutual_authentication" {
    for_each = aws_lb_trust_store.origin_pull

    content {
      mode            = "verify"
      trust_store_arn = mutual_authentication.value.arn
    }
  }

  tags = local.common_tags

  # Never accept traffic before the web ACL is associated.
  depends_on = [aws_wafv2_web_acl_association.this]
}
