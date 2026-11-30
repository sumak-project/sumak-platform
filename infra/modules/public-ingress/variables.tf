variable "name" {
  description = "Name prefix of the ingress resources (the load balancer name is limited to 32 characters)."
  type        = string
}

variable "vpc_id" {
  description = "VPC that hosts the node group."
  type        = string
}

variable "public_subnet_id" {
  description = "Public subnet for the NAT gateway and the NLB. It must be in the zone of the proxy node."
  type        = string
}

variable "application_route_table_id" {
  description = "Route table of the single application subnet that gets internet egress."
  type        = string
}

variable "eip_allocation_id" {
  description = "Reserved Elastic IP attached to the NLB."
  type        = string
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
  description = "Fixed NodePort of the proxy service."
  type        = number
  default     = 30443

  validation {
    condition     = var.node_port >= 30000 && var.node_port <= 32767
    error_message = "node_port must be in the Kubernetes NodePort range."
  }
}

variable "tags" {
  description = "Tags applied to ingress resources."
  type        = map(string)
  default     = {}
}
