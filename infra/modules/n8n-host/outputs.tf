output "instance_id" {
  description = "SSM-managed n8n instance ID."
  value       = aws_instance.n8n.id
}

output "webhook_url" {
  description = "Public HTTPS endpoint; only POST /hooks/v1/notify-telegram is routed."
  value       = "https://${aws_eip.n8n.public_ip}.sslip.io/hooks/v1/notify-telegram"
}

output "ssm_port_forwarding" {
  description = "Use this command to access the n8n editor locally through SSM."
  value       = "aws ssm start-session --target ${aws_instance.n8n.id} --document-name AWS-StartPortForwardingSession --parameters '{\"portNumber\":[\"5678\"],\"localPortNumber\":[\"5678\"]}'"
}

output "additional_webhook_urls" {
  description = "Webhook URL of each additional environment."
  value       = { for e in var.additional_environments : e => "https://${aws_eip.n8n.public_ip}.sslip.io/hooks/v1/${lower(e)}/notify-telegram" }
}

output "bootstrap_script" {
  description = "First-boot script with the current files; it holds parameter names only, no secret."
  value       = local.user_data
}
