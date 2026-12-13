output "security_group_id" {
  description = "Security group of the internal load balancer; the client needs egress to it."
  value       = aws_security_group.link.id
}

output "url" {
  description = "Internal URL of the signed link completion endpoint."
  value       = "http://${aws_lb.link.dns_name}:${var.listener_port}/internal/telegram/link"
}
