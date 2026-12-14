output "security_group_id" {
  description = "Source group for private endpoint access from the n8n host."
  value       = aws_security_group.n8n.id
}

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

output "bootstrap_script" {
  description = "First-boot script with the current files; it holds parameter names only, no secret."
  value       = local.user_data
}

output "public_ip" {
  description = "Elastic IP of the host; it names the webhook certificate (<ip>.sslip.io)."
  value       = aws_eip.n8n.public_ip
}

output "private_ip" {
  description = "Private address of the host inside its VPC."
  value       = aws_instance.n8n.private_ip
}
