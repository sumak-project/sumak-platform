variable "name" {
  description = "Name of the application load balancer and prefix of its resources."
  type        = string

  validation {
    condition     = length(var.name) <= 24
    error_message = "name must leave room for the 32 character target group name."
  }
}

variable "vpc_id" {
  description = "VPC that hosts the node group."
  type        = string
}

variable "subnet_ids" {
  description = "Public subnet IDs spanning at least two availability zones."
  type        = list(string)

  validation {
    condition     = length(distinct(var.subnet_ids)) >= 2
    error_message = "subnet_ids must contain at least two distinct public subnets."
  }
}

variable "node_security_group_id" {
  description = "Security group of the worker nodes."
  type        = string
}

variable "autoscaling_group_name" {
  description = "Auto Scaling group of the node group."
  type        = string
}

variable "node_port" {
  description = "Fixed HTTPS NodePort of the api-gateway service."
  type        = number

  validation {
    condition     = var.node_port >= 30000 && var.node_port <= 32767
    error_message = "node_port must be in the Kubernetes NodePort range."
  }
}

variable "certificate_arn" {
  description = "ACM certificate imported outside Terraform (scripts/security/entry_certificate.sh)."
  type        = string

  validation {
    condition     = can(regex("^arn:aws:acm:us-east-1:[0-9]{12}:certificate/", var.certificate_arn))
    error_message = "certificate_arn must be a us-east-1 ACM certificate ARN."
  }
}

variable "operator_ingress_cidrs" {
  description = "Operator IPv4 addresses allowed to reach the entry besides Cloudflare. Never commit them."
  type        = set(string)
  default     = []

  validation {
    condition = alltrue([
      for cidr in var.operator_ingress_cidrs :
      can(cidrnetmask(cidr)) && try(tonumber(split("/", cidr)[1]) >= 24, false)
    ])
    error_message = "operator_ingress_cidrs accepts IPv4 CIDRs of /24 or narrower."
  }
}

variable "public_ingress" {
  description = "Admits any IPv4 client on 443, and on 80 for the HTTPS redirect. For a DNS-only public hostname."
  type        = bool
  default     = false
}

variable "origin_pull_trust_store" {
  description = "S3 location of the CA bundle for Cloudflare Authenticated Origin Pulls. Null disables mutual TLS."
  type = object({
    bucket = string
    key    = string
  })
  default  = null
  nullable = true
}

variable "rate_limit" {
  description = "Requests allowed per client address in five minutes."
  type        = number
  default     = 1000

  validation {
    condition     = var.rate_limit >= 10
    error_message = "rate_limit must be at least 10."
  }
}

variable "health_check_path" {
  description = "Technical health endpoint exposed by the logical gateway."
  type        = string
  default     = "/health/ready"
}

variable "health_check_interval" {
  description = "Seconds between target health checks."
  type        = number
  default     = 30
}

variable "deregistration_delay" {
  description = "Seconds allowed for connection draining."
  type        = number
  default     = 60
}

variable "idle_timeout" {
  description = "ALB idle timeout in seconds."
  type        = number
  default     = 120
}

variable "tags" {
  description = "Tags applied to entry resources."
  type        = map(string)
  default     = {}
}
