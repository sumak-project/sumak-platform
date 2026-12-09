variable "aws_region" {
  description = "AWS region for this reusable environment deployment."
  type        = string
  default     = "us-east-1"
}

variable "environment" {
  description = "Environment label used in resource names and n8n messages."
  type        = string
  default     = "DEV"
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

variable "additional_environments" {
  description = "Further non-production environments served by the same host, each with its own workflow and secrets."
  type        = list(string)
  default     = []

  validation {
    condition     = alltrue([for e in var.additional_environments : e == "QA"]) && (length(var.additional_environments) == 0 || var.environment == "DEV")
    error_message = "Only the DEV host may also serve QA."
  }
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
