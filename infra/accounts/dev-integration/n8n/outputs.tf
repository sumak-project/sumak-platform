output "instance_id" {
  description = "SSM-managed n8n instance ID."
  value       = module.n8n.instance_id
}

output "webhook_url" {
  description = "Webhook URL; only the notification paths are routed."
  value       = module.n8n.webhook_url
}

output "additional_webhook_urls" {
  description = "Webhook URL of each additional environment."
  value       = module.n8n.additional_webhook_urls
}

output "ssm_port_forwarding" {
  description = "Reaches the n8n editor locally through SSM."
  value       = module.n8n.ssm_port_forwarding
}

output "bootstrap_script" {
  description = "First-boot script; parameter names only, no secret."
  value       = module.n8n.bootstrap_script
}
