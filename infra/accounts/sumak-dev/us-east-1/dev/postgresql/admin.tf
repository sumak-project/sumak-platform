# Private SSM administrative path used to provision database roles.
variable "admin_security_group_id" {
  description = "Existing SSM bastion security group ID used to provision database roles."
  type        = string
}

resource "aws_vpc_security_group_ingress_rule" "admin" {
  security_group_id            = module.private_postgresql.security_group_id
  referenced_security_group_id = var.admin_security_group_id
  description                  = "Database role provisioning through the private SSM bastion."
  from_port                    = 5432
  to_port                      = 5432
  ip_protocol                  = "tcp"
}

resource "aws_vpc_security_group_egress_rule" "admin" {
  security_group_id            = var.admin_security_group_id
  referenced_security_group_id = module.private_postgresql.security_group_id
  description                  = "SSM bastion to private PostgreSQL."
  from_port                    = 5432
  to_port                      = 5432
  ip_protocol                  = "tcp"
}
