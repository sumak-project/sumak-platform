locals {
  common_tags = merge(var.tags, {
    ManagedBy = "Terraform"
    Tier      = "data"
  })

  # Owners may share one security group (EKS pods use the cluster security
  # group), and AWS rejects duplicate rules, so create one rule per group.
  owners_by_security_group = {
    for owner, id in var.owner_security_group_ids : id => owner...
  }
  owner_ingress = {
    for id, owners in local.owners_by_security_group : join("-", sort(owners)) => id
  }
}

resource "aws_db_subnet_group" "this" {
  name       = var.name
  subnet_ids = var.private_subnet_ids
  tags       = local.common_tags
}

resource "aws_security_group" "this" {
  name        = "${var.name}-postgresql"
  description = "Private PostgreSQL access for the identity and config owners only."
  vpc_id      = var.vpc_id
  tags        = local.common_tags
}

resource "aws_vpc_security_group_ingress_rule" "owner" {
  for_each = local.owner_ingress

  security_group_id            = aws_security_group.this.id
  referenced_security_group_id = each.value
  description                  = "${each.key} service access to owned PostgreSQL databases."
  from_port                    = 5432
  to_port                      = 5432
  ip_protocol                  = "tcp"
}

resource "aws_db_parameter_group" "this" {
  name   = "${var.name}-postgres16"
  family = "postgres16"

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }

  tags = local.common_tags
}

resource "aws_db_instance" "this" {
  identifier = var.name

  engine         = "postgres"
  engine_version = var.engine_version
  instance_class = var.instance_class

  allocated_storage = var.allocated_storage
  storage_type      = "gp2"
  storage_encrypted = true

  username                    = "sumak_admin"
  manage_master_user_password = true
  port                        = 5432

  db_subnet_group_name   = aws_db_subnet_group.this.name
  parameter_group_name   = aws_db_parameter_group.this.name
  vpc_security_group_ids = [aws_security_group.this.id]
  publicly_accessible    = false
  multi_az               = var.multi_az

  auto_minor_version_upgrade = true
  backup_retention_period    = var.backup_retention_period
  copy_tags_to_snapshot      = true

  deletion_protection       = true
  skip_final_snapshot       = false
  final_snapshot_identifier = "${var.name}-final"

  tags = local.common_tags
}

resource "aws_secretsmanager_secret" "owner_credentials" {
  for_each = toset(flatten([
    for owner in var.secret_owners : ["${owner}-runtime", "${owner}-migration"]
  ]))

  name                    = "${var.name}/${each.value}"
  description             = "Credential placeholder populated through the authorized database bootstrap procedure."
  recovery_window_in_days = var.secret_recovery_window_in_days
  tags                    = merge(local.common_tags, { Owner = split("-", each.value)[0] })
}
