variable "aws_region" {
  description = "AWS region for this reusable environment deployment."
  type        = string
  default     = "us-east-1"
}

variable "environment" {
  description = "Environment label used in resource names and n8n messages."
  type        = string
  validation {
    condition     = contains(["DEV", "QA", "PROD"], var.environment)
    error_message = "Choose one environment: DEV, QA or PROD."
  }
}

variable "name_prefix" {
  description = "Lowercase prefix for n8n infrastructure resources."
  type        = string
  default     = "sumak-dev-n8n"
}

variable "instance_type" {
  description = "Small SSM-managed n8n host."
  type        = string
  default     = "t3.small"
}

variable "vpc_id" {
  description = "VPC for the n8n host. Null selects the account default VPC."
  type        = string
  default     = null
  nullable    = true
}

variable "subnet_id" {
  description = "Public subnet for the Elastic-IP-associated n8n host. Null selects a default subnet."
  type        = string
  default     = null
  nullable    = true
}

variable "instance_profile_name" {
  description = "Pre-existing Learner Lab instance profile that grants SSM and Parameter Store access."
  type        = string
  default     = "LabInstanceProfile"
}

variable "activate_service" {
  description = "Start n8n and publish its workflow at first boot. False provisions the host only."
  type        = bool
  default     = true
}

variable "tls_mode" {
  description = "acme: Let's Encrypt for <ip>.sslip.io (needs outbound ACME and that name). selfsigned: the Elastic IP itself with a self-signed certificate that config-svc pins; works with no domain and moves to acme by changing this value."
  type        = string
  default     = "acme"

  validation {
    condition     = contains(["acme", "selfsigned"], var.tls_mode)
    error_message = "tls_mode must be acme or selfsigned."
  }
}

variable "image_digests" {
  description = "Digests of n8n, n8n-postgres and n8n-nginx pushed to this account's sumak/<environment>/ repositories. Empty keeps the references of the compose file."
  type        = map(string)
  default     = {}

  validation {
    condition = length(var.image_digests) == 0 || (
      length(setsubtract(["n8n", "n8n-postgres", "n8n-nginx"], keys(var.image_digests))) == 0 &&
      alltrue([for d in values(var.image_digests) : can(regex("^sha256:[0-9a-f]{64}$", d))])
    )
    error_message = "image_digests must be empty or hold a sha256 digest for n8n, n8n-postgres and n8n-nginx."
  }
}

variable "private_egress" {
  description = "Extra TCP egress of the host toward private security groups (for example the Telegram link path)."
  type = list(object({
    description       = string
    port              = number
    security_group_id = string
  }))
  default = []
}
