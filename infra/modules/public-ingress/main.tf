# Egress for one application subnet (ACME) and a TCP pass-through NLB: TLS ends
# in the in-cluster proxy.
resource "aws_eip" "nat" {
  domain = "vpc"

  tags = merge(var.tags, { Name = "${var.name}-nat" })
}

resource "aws_nat_gateway" "this" {
  allocation_id = aws_eip.nat.allocation_id
  subnet_id     = var.public_subnet_id

  tags = merge(var.tags, { Name = "${var.name}-nat" })
}

resource "aws_route" "application_egress" {
  route_table_id         = var.application_route_table_id
  destination_cidr_block = "0.0.0.0/0"
  nat_gateway_id         = aws_nat_gateway.this.id
}

resource "aws_security_group" "nlb" {
  name        = "${var.name}-nlb"
  description = "Public HTTPS to the ingress load balancer."
  vpc_id      = var.vpc_id

  tags = merge(var.tags, { Name = "${var.name}-nlb" })
}

resource "aws_vpc_security_group_ingress_rule" "nlb_https" {
  security_group_id = aws_security_group.nlb.id
  description       = "HTTPS from the internet."
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443

  tags = var.tags
}

resource "aws_vpc_security_group_egress_rule" "nlb_to_nodes" {
  security_group_id            = aws_security_group.nlb.id
  description                  = "Traffic and health checks to the proxy NodePort."
  referenced_security_group_id = var.node_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = var.node_port
  to_port                      = var.node_port

  tags = var.tags
}

resource "aws_vpc_security_group_ingress_rule" "nodes_from_nlb" {
  security_group_id            = var.node_security_group_id
  description                  = "Proxy NodePort from the ingress load balancer only."
  referenced_security_group_id = aws_security_group.nlb.id
  ip_protocol                  = "tcp"
  from_port                    = var.node_port
  to_port                      = var.node_port

  tags = var.tags
}

# Reviewed public entry balancer: AWS-0053 is waived for entry balancers only.
#trivy:ignore:AVD-AWS-0053
resource "aws_lb" "this" {
  name                             = var.name
  load_balancer_type               = "network"
  internal                         = false
  security_groups                  = [aws_security_group.nlb.id]
  enable_cross_zone_load_balancing = true

  subnet_mapping {
    subnet_id     = var.public_subnet_id
    allocation_id = var.eip_allocation_id
  }

  tags = var.tags
}

# Targets in zones without an NLB subnet stay unused; the node in the NLB zone
# forwards to the proxy pod.
resource "aws_lb_target_group" "https" {
  name        = "${var.name}-https"
  port        = var.node_port
  protocol    = "TCP"
  target_type = "instance"
  vpc_id      = var.vpc_id

  health_check {
    protocol = "TCP"
    port     = "traffic-port"
  }

  tags = var.tags
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.this.arn
  port              = 443
  protocol          = "TCP"

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.https.arn
  }

  tags = var.tags
}

resource "aws_autoscaling_attachment" "nodes" {
  autoscaling_group_name = var.autoscaling_group_name
  lb_target_group_arn    = aws_lb_target_group.https.arn
}
