# Static mounts: the node role needs no provisioning permissions. Keep the
# filesystem independent of the node group and Kubernetes claim lifecycle.
data "aws_eks_cluster" "qa" {
  name = module.control_plane.cluster_name

  # Defer the read to apply on a fresh account, where the cluster does not exist at plan time.
  depends_on = [module.control_plane]
}

resource "aws_efs_file_system" "brokers" {
  creation_token         = "sumak-qa-brokers"
  availability_zone_name = "us-east-1a"
  encrypted              = true
  throughput_mode        = "bursting"
  tags                   = { Name = "sumak-qa-brokers" }
}

resource "aws_efs_backup_policy" "brokers" {
  file_system_id = aws_efs_file_system.brokers.id
  backup_policy {
    status = "DISABLED"
  }
}

resource "aws_efs_access_point" "broker" {
  for_each       = { kafka = { uid = 1000, gid = 1000 }, rabbitmq = { uid = 100, gid = 101 } }
  file_system_id = aws_efs_file_system.brokers.id
  tags           = { Name = "sumak-qa-${each.key}" }

  posix_user {
    uid = each.value.uid
    gid = each.value.gid
  }
  root_directory {
    path = "/${each.key}"
    creation_info {
      owner_uid   = each.value.uid
      owner_gid   = each.value.gid
      permissions = "700"
    }
  }
}

resource "aws_efs_file_system_policy" "brokers" {
  file_system_id = aws_efs_file_system.brokers.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { AWS = "*" }
      Action    = ["elasticfilesystem:ClientMount", "elasticfilesystem:ClientWrite"]
      Resource  = aws_efs_file_system.brokers.arn
      Condition = {
        Bool         = { "aws:SecureTransport" = "true", "elasticfilesystem:AccessedViaMountTarget" = "true" }
        StringEquals = { "elasticfilesystem:AccessPointArn" = [for ap in aws_efs_access_point.broker : ap.arn] }
      }
    }]
  })
}

resource "aws_security_group" "broker_mount" {
  name        = "sumak-qa-broker-mount"
  description = "Private QA broker storage"
  vpc_id      = data.aws_vpc.this.id
}

resource "aws_vpc_security_group_ingress_rule" "broker_mount" {
  security_group_id            = aws_security_group.broker_mount.id
  referenced_security_group_id = data.aws_eks_cluster.qa.vpc_config[0].cluster_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = 2049
  to_port                      = 2049
  description                  = "NFS from QA EKS nodes"
}

resource "aws_efs_mount_target" "brokers" {
  file_system_id  = aws_efs_file_system.brokers.id
  subnet_id       = one([for s in data.aws_subnet.private : s.id if s.availability_zone == aws_efs_file_system.brokers.availability_zone_name])
  security_groups = [aws_security_group.broker_mount.id]
  depends_on      = [aws_efs_file_system_policy.brokers]
}

resource "aws_eks_addon" "efs" {
  cluster_name  = module.control_plane.cluster_name
  addon_name    = "aws-efs-csi-driver"
  addon_version = "v4.0.0-eksbuild.1"
  depends_on    = [module.managed_node_group, aws_efs_mount_target.brokers]
}
