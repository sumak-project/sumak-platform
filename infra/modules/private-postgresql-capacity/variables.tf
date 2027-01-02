variable "name" {
  description = "Name of the private PostgreSQL instance."
  type        = string
}

variable "vpc_id" {
  description = "VPC that contains the private data subnets."
  type        = string
}

variable "private_subnet_ids" {
  description = "Private data subnet IDs in distinct availability zones."
  type        = list(string)

  validation {
    condition     = length(var.private_subnet_ids) >= 2
    error_message = "At least two private data subnets are required."
  }
}

variable "owner_security_group_ids" {
  description = "Service security groups allowed to reach PostgreSQL."
  type        = map(string)

  validation {
    condition     = alltrue([for owner in ["identity", "config"] : contains(keys(var.owner_security_group_ids), owner)])
    error_message = "owner_security_group_ids must at least contain identity and config."
  }
}

variable "secret_recovery_window_in_days" {
  description = "Secrets Manager recovery window for the owner credential secrets. 0 deletes immediately (ephemeral environments that are rebuilt by name); 7 to 30 keeps them recoverable."
  type        = number
  default     = 7

  validation {
    condition     = var.secret_recovery_window_in_days == 0 || (var.secret_recovery_window_in_days >= 7 && var.secret_recovery_window_in_days <= 30)
    error_message = "secret_recovery_window_in_days must be 0 or between 7 and 30."
  }
}

variable "secret_owners" {
  description = "Service owners whose runtime and migration credential secrets are created."
  type        = set(string)
  default     = ["identity", "config"]
}

variable "instance_class" {
  description = "Learner Lab-compatible RDS instance class."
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

variable "engine_version" {
  description = "PostgreSQL engine version approved for this environment."
  type        = string
  default     = "16.13"
}

variable "tags" {
  description = "Additional resource tags."
  type        = map(string)
  default     = {}
}

variable "multi_az" {
  description = "Synchronous standby in a second AZ. QA keeps false (rebuildable, half the cost); PROD sets true."
  type        = bool
  default     = false
}

variable "backup_retention_period" {
  description = "Days of automated backups. QA keeps 1 (rebuildable); PROD sets 7 for point-in-time recovery."
  type        = number
  default     = 1

  validation {
    condition     = var.backup_retention_period >= 1 && var.backup_retention_period <= 35
    error_message = "Backup retention must be between 1 and 35 days."
  }
}
