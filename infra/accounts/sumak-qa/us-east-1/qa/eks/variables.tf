variable "cluster_role_arn" {
  description = "ARN of the pre-provisioned Learner Lab QA EKS cluster role."
  type        = string
  default     = "arn:aws:iam::043043557437:role/c237114a5951313l18765384t1w043043-LabEksClusterRole-qIAmJfjb2pFa"

  validation {
    condition     = can(regex("^arn:aws:iam::043043557437:role/(.*/)?[^/]*LabEksClusterRole[^/]*$", var.cluster_role_arn))
    error_message = "cluster_role_arn must reference the pre-provisioned Learner Lab EKS cluster role in the assigned QA account."
  }
}

variable "cluster_version" {
  description = "Reviewed Kubernetes minor version for the QA EKS control plane."
  type        = string
  default     = "1.36"

  validation {
    condition     = contains(["1.32", "1.33", "1.34", "1.35", "1.36", "1.37"], var.cluster_version)
    error_message = "cluster_version must be one of the reviewed EKS minor versions."
  }
}

variable "node_role_arn" {
  description = "ARN of the existing Learner Lab QA EKS node role."
  type        = string
  default     = "arn:aws:iam::043043557437:role/c237114a5951313l18765384t1w043043557-LabEksNodeRole-Rta6wWtOO3Ey"

  validation {
    condition     = can(regex("^arn:aws:iam::043043557437:role/(.*/)?[^/]*LabEksNodeRole[^/]*$", var.node_role_arn))
    error_message = "node_role_arn must reference the pre-provisioned Learner Lab EKS node role in the assigned QA account."
  }
}

variable "private_subnet_ids" {
  description = "Three existing QA private application/EKS subnet IDs."
  type        = list(string)

  validation {
    condition     = length(var.private_subnet_ids) == 3 && length(distinct(var.private_subnet_ids)) == 3
    error_message = "private_subnet_ids must contain exactly three distinct private subnets."
  }
}

variable "availability_zones" {
  description = "Three distinct QA availability zones corresponding to private_subnet_ids."
  type        = list(string)
  default     = ["us-east-1a", "us-east-1b", "us-east-1c"]

  validation {
    condition     = length(var.availability_zones) == 3 && length(distinct(var.availability_zones)) == 3
    error_message = "availability_zones must contain exactly three distinct zones."
  }
}

variable "root_volume_size" {
  description = "Encrypted gp2 node root volume size in GiB."
  type        = number
  default     = 50

  validation {
    condition     = var.root_volume_size >= 20 && var.root_volume_size <= 100
    error_message = "root_volume_size must be between 20 and 100 GiB."
  }
}
