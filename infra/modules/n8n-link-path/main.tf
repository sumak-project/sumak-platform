# Private path n8n host -> notification-svc signed link listener (SCRUM-305): an internal NLB with stable DNS in
# front of a NodePort of the private worker nodes. Only the n8n security group reaches the NLB and only the NLB
# reaches the NodePort; nothing is exposed to the Internet.
locals {
  common_tags = merge(var.tags, {
    ManagedBy = "Terraform"
  })
}

resource "aws_security_group" "link" {
  name        = "${var.name}-n8n-link"
  description = "Internal load balancer from the n8n host to the Telegram link NodePort."
  vpc_id      = var.vpc_id

  tags = merge(local.common_tags, { Name = "${var.name}-n8n-link" })
}

resource "aws_vpc_security_group_ingress_rule" "link_from_n8n" {
  security_group_id            = aws_security_group.link.id
  description                  = "Signed link completion from the n8n host only."
  referenced_security_group_id = var.client_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = var.listener_port
  to_port                      = var.listener_port

  tags = local.common_tags
}

resource "aws_vpc_security_group_egress_rule" "link_to_nodes" {
  security_group_id            = aws_security_group.link.id
  description                  = "Traffic and health checks to the link NodePort."
  referenced_security_group_id = var.node_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = var.node_port
  to_port                      = var.node_port

  tags = local.common_tags
}

resource "aws_vpc_security_group_ingress_rule" "nodes_from_link" {
  security_group_id            = var.node_security_group_id
  description                  = "Telegram link NodePort from the internal load balancer only."
  referenced_security_group_id = aws_security_group.link.id
  ip_protocol                  = "tcp"
  from_port                    = var.node_port
  to_port                      = var.node_port

  tags = local.common_tags
}

resource "aws_lb" "link" {
  name               = "${var.name}-n8n-link"
  internal           = true
  load_balancer_type = "network"
  security_groups    = [aws_security_group.link.id]
  subnets            = var.subnet_ids

  enable_cross_zone_load_balancing = true

  tags = local.common_tags
}

resource "aws_lb_target_group" "link" {
  name               = "${var.name}-n8n-link"
  port               = var.node_port
  protocol           = "TCP"
  vpc_id             = var.vpc_id
  target_type        = "instance"
  preserve_client_ip = false

  health_check {
    protocol = "TCP"
    port     = "traffic-port"
  }

  tags = local.common_tags
}

resource "aws_autoscaling_attachment" "nodes" {
  autoscaling_group_name = var.autoscaling_group_name
  lb_target_group_arn    = aws_lb_target_group.link.arn
}

# Plain TCP inside the VPC: the request itself is authenticated (credential and HMAC signature).
resource "aws_lb_listener" "link" {
  load_balancer_arn = aws_lb.link.arn
  port              = var.listener_port
  protocol          = "TCP"

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.link.arn
  }

  tags = local.common_tags
}
