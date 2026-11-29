# QA-only private SSM bastion. Mirrors the working DEV bastion root in
# infra/modules. Learner Lab: pre-provisioned LabInstanceProfile only; no public
# SSH, no inbound rules, no invented IAM. Counts keep within 9 EC2 / 32 vCPU,
# leaving room for one n8n instance. No DEV ARN, state, network, or data.
provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["043043557437"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "bastion"
    }
  }
}

data "terraform_remote_state" "network" {
  backend = "s3"

  config = {
    bucket       = "sumak-qa-tfstate-043043557437-us-east-1"
    key          = "us-east-1/qa/network/terraform.tfstate"
    region       = "us-east-1"
    profile      = "sumak-qa"
    encrypt      = true
    use_lockfile = true
  }
}

module "private_ssm_bastion" {
  source = "../../../../../modules/private-ssm-bastion"

  name                  = "sumak-qa"
  vpc_id                = data.terraform_remote_state.network.outputs.vpc_id
  vpc_cidr              = "10.20.0.0/16"
  subnet_id             = data.terraform_remote_state.network.outputs.subnet_ids_by_tier.application["us-east-1a"]
  private_subnet_ids    = toset(values(data.terraform_remote_state.network.outputs.subnet_ids_by_tier.application))
  instance_profile_name = "LabInstanceProfile"

  existing_running_ec2_count  = var.existing_running_ec2_count
  existing_running_vcpu_count = var.existing_running_vcpu_count

  tags = {
    Environment = "qa"
    Project     = "SUMAK"
  }
}
