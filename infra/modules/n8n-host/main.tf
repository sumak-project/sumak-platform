data "aws_vpc" "default" {
  count   = var.vpc_id == null ? 1 : 0
  default = true
}

data "aws_subnets" "default" {
  count = var.subnet_id == null ? 1 : 0

  filter {
    name   = "default-for-az"
    values = ["true"]
  }
}

data "aws_caller_identity" "current" {}

data "aws_ssm_parameter" "al2023_ami" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

data "aws_iam_instance_profile" "lab" {
  name = var.instance_profile_name
}

locals {
  vpc_id           = var.vpc_id != null ? var.vpc_id : data.aws_vpc.default[0].id
  subnet_id        = var.subnet_id != null ? var.subnet_id : tolist(data.aws_subnets.default[0].ids)[0]
  parameter_prefix = "/sumak/${lower(var.environment)}/n8n"
  deploy_dir       = "${path.module}/../../../integration/n8n/deploy"
  # The compose file pins the DEV integration repositories; with image_digests the same three services run the
  # images of this account's own repositories (sumak/<env>/<name>) at the pushed digests.
  compose_source = file("${local.deploy_dir}/docker-compose.yml")
  # The QA PostgreSQL Alpine image runs as postgres (70:70), not root.
  tmpfs_options = "o: size=384m,nosuid,nodev"
  compose_pinned = var.environment == "QA" ? replace(
    local.compose_source, local.tmpfs_options, "${local.tmpfs_options},uid=70,gid=70,mode=0700"
  ) : local.compose_source
  compose = length(var.image_digests) == 0 ? local.compose_pinned : replace(replace(replace(local.compose_pinned,
    "/sumak/dev-integration/n8n:[^@ ]+@sha256:[0-9a-f]{64}/", "sumak/${lower(var.environment)}/n8n@${lookup(var.image_digests, "n8n", "")}"),
    "/sumak/dev-integration/n8n-postgres:[^@ ]+@sha256:[0-9a-f]{64}/", "sumak/${lower(var.environment)}/n8n-postgres@${lookup(var.image_digests, "n8n-postgres", "")}"),
  "/sumak/dev-integration/n8n-nginx:[^@ ]+@sha256:[0-9a-f]{64}/", "sumak/${lower(var.environment)}/n8n-nginx@${lookup(var.image_digests, "n8n-nginx", "")}")
  user_data = templatefile("${path.module}/user-data.sh.tftpl", {
    environment               = var.environment
    activate_service          = var.activate_service
    aws_region                = var.aws_region
    public_host               = var.tls_mode == "selfsigned" ? aws_eip.n8n.public_ip : "${aws_eip.n8n.public_ip}.sslip.io"
    tls_mode                  = var.tls_mode
    parameter_prefix          = local.parameter_prefix
    compose_b64               = base64encode(local.compose)
    image_registry            = "${data.aws_caller_identity.current.account_id}.dkr.ecr.${var.aws_region}.amazonaws.com"
    nginx_conf_b64            = filebase64("${local.deploy_dir}/nginx.conf")
    nginx_site_b64            = filebase64("${local.deploy_dir}/default.conf.template")
    nginx_site_selfsigned_b64 = filebase64("${local.deploy_dir}/default.selfsigned.conf.template")
    start_b64                 = filebase64("${local.deploy_dir}/start.sh")
    workflow_gzip_b64         = base64gzip(file("${path.module}/../../../integration/n8n/workflows/sumak-notify-telegram.json"))
    link_workflow_gzip_b64    = base64gzip(file("${path.module}/../../../integration/n8n/workflows/sumak-telegram-link.json"))
  })
}

resource "aws_security_group" "n8n" {
  name        = var.name_prefix
  description = "Public TLS ingress only for the SUMAK ${var.environment} n8n notification webhook."
  vpc_id      = local.vpc_id

  ingress {
    description = "HTTP only for ACME validation and webhook HTTPS redirects."
    from_port   = 80
    to_port     = 80
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  ingress {
    description = "HTTPS notification webhook."
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    cidr_blocks = ["0.0.0.0/0"]
  }

  egress {
    description = "HTTPS only: SSM, image pulls, ACME and the Telegram Bot API."
    from_port   = 443
    to_port     = 443
    protocol    = "tcp"
    # Temporary exception approved by the project owner on 2026-11-29 (SCRUM-107): these
    # endpoints publish no stable CIDR set. Follow-up: filtered egress; see DEPLOY_DEV.md.
    #trivy:ignore:AVD-AWS-0104
    cidr_blocks = ["0.0.0.0/0"]
  }

  dynamic "egress" {
    for_each = var.private_egress

    content {
      description     = egress.value.description
      from_port       = egress.value.port
      to_port         = egress.value.port
      protocol        = "tcp"
      security_groups = [egress.value.security_group_id]
    }
  }
}

resource "aws_eip" "n8n" {
  domain = "vpc"
}

resource "aws_instance" "n8n" {
  ami                    = data.aws_ssm_parameter.al2023_ami.value
  instance_type          = var.instance_type
  subnet_id              = local.subnet_id
  vpc_security_group_ids = [aws_security_group.n8n.id]
  iam_instance_profile   = data.aws_iam_instance_profile.lab.name
  # The default subnet assigns the primary public address; the EIP association makes it stable.
  associate_public_ip_address = true
  user_data_replace_on_change = false
  # Compressed: the script with its files exceeds the 16 KB limit otherwise.
  user_data_base64 = base64gzip(local.user_data)

  root_block_device {
    encrypted   = true
    volume_type = "gp3"
    volume_size = 20
  }

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  tags = {
    Name = var.name_prefix
  }

  # A running host keeps its Docker volumes: a new AMI or first-boot script never
  # replaces or stops it. Apply changes with the bootstrap_script output through SSM.
  lifecycle {
    ignore_changes = [ami, user_data, user_data_base64]
  }
}

resource "aws_eip_association" "n8n" {
  allocation_id = aws_eip.n8n.id
  instance_id   = aws_instance.n8n.id
}
