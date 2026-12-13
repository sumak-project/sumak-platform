variable "name" {
  description = "Environment prefix of the resources, for example sumak-qa."
  type        = string
}

variable "vpc_id" {
  description = "Environment VPC."
  type        = string
}

variable "subnet_ids" {
  description = "Private application subnets of the worker nodes."
  type        = list(string)
}

variable "client_security_group_id" {
  description = "Security group of the n8n host, the only allowed client."
  type        = string
}

variable "node_security_group_id" {
  description = "Security group of the worker nodes."
  type        = string
}

variable "autoscaling_group_name" {
  description = "Auto Scaling group of the managed node group."
  type        = string
}

variable "listener_port" {
  description = "Port of the internal load balancer."
  type        = number
  default     = 8081
}

variable "node_port" {
  description = "NodePort of the notification-svc link Service; must match scripts/sumak/deploy.py."
  type        = number
  default     = 30481
}

variable "tags" {
  description = "Extra resource tags."
  type        = map(string)
  default     = {}
}
