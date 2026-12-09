variable "vpc_id" {
  description = "Existing QA VPC ID."
  type        = string
}

variable "private_data_subnet_ids" {
  description = "Existing QA private data subnet IDs."
  type        = list(string)
}

variable "identity_service_security_group_id" {
  description = "Existing identity service security group ID."
  type        = string
}

variable "config_service_security_group_id" {
  description = "Existing config service security group ID."
  type        = string
}
