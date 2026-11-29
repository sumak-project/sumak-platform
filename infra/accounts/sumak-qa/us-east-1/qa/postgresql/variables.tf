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

variable "instance_class" {
  description = "Learner Lab-compatible RDS instance class; at most db.t3.medium."
  type        = string
  default     = "db.t3.medium"

  validation {
    condition     = contains(["db.t3.micro", "db.t3.small", "db.t3.medium"], var.instance_class)
    error_message = "The instance class must not exceed a db.t3.medium."
  }
}

variable "allocated_storage" {
  description = "Allocated gp2 storage in GiB."
  type        = number
  default     = 20

  validation {
    condition     = var.allocated_storage >= 20 && var.allocated_storage <= 100
    error_message = "Allocated storage must be between 20 and 100 GiB."
  }
}
