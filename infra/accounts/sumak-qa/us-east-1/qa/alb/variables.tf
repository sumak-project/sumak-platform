variable "certificate_arn" {
  description = "Optional QA ACM certificate ARN (scripts/security/entry_certificate.sh). Empty: the module generates a self-signed certificate (browsers warn)."
  type        = string
  default     = ""
}

variable "additional_dns_names" {
  description = "Public QA host(s) added to the self-signed certificate SAN; the CLI derives it from SUMAK_QA_WEB_ORIGIN."
  type        = list(string)
  default     = []
}

variable "operator_ingress_cidrs" {
  description = "Operator addresses, supplied in the untracked operator.auto.tfvars."
  type        = set(string)
  default     = []
}

variable "origin_pull_trust_store" {
  description = "CA bundle for Cloudflare Authenticated Origin Pulls. Null keeps mutual TLS disabled."
  type = object({
    bucket = string
    key    = string
  })
  default  = null
  nullable = true
}
