module "n8n" {
  source = "../../../modules/n8n-host"

  environment             = "DEV"
  name_prefix             = "sumak-dev-n8n"
  additional_environments = ["QA"]
  activate_service        = true
}

moved {
  from = aws_security_group.n8n
  to   = module.n8n.aws_security_group.n8n
}

moved {
  from = aws_eip.n8n
  to   = module.n8n.aws_eip.n8n
}

moved {
  from = aws_instance.n8n
  to   = module.n8n.aws_instance.n8n
}

moved {
  from = aws_eip_association.n8n
  to   = module.n8n.aws_eip_association.n8n
}

# Rebuilt host images (infra/images), pulled by digest by the instance.
module "nginx_ecr" {
  source = "../../../modules/ecr-repository"

  repository_name = "sumak/dev-integration/n8n-nginx"

  tags = {
    Artifact    = "n8n-nginx"
    Environment = "DEV"
    Project     = "SUMAK"
  }
}

module "n8n_ecr" {
  source = "../../../modules/ecr-repository"

  repository_name = "sumak/dev-integration/n8n"

  tags = {
    Artifact    = "n8n"
    Environment = "DEV"
    Project     = "SUMAK"
  }
}

module "postgres_ecr" {
  source = "../../../modules/ecr-repository"

  repository_name = "sumak/dev-integration/n8n-postgres"

  tags = {
    Artifact    = "n8n-postgres"
    Environment = "DEV"
    Project     = "SUMAK"
  }
}
