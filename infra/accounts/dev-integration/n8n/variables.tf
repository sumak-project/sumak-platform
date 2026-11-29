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
