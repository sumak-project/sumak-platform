variable "n8n_instance_name" {
  description = "Name tag of the shared non-production n8n instance."
  type        = string
  default     = "sumak-dev-n8n"
}

variable "webhook_host" {
  description = "Public host name of the n8n webhook certificate."
  type        = string
  default     = "54.156.75.22.sslip.io"
}
