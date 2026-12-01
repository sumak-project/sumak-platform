variable "n8n_instance_name" {
  description = "Name tag of the running DEV n8n instance."
  type        = string
  default     = "sumak-dev-n8n"
}

variable "webhook_host" {
  description = "Public host name of the DEV n8n webhook certificate."
  type        = string
  default     = "54.156.75.22.sslip.io"
}

variable "account_id" {
  description = "AWS account ID that owns this DEV environment."
  type        = string
  default     = "632080579751"
}

variable "integration_account_id" {
  description = "AWS account ID of the shared n8n integration account."
  type        = string
  default     = "772355916718"
}
