output "arn" {
  description = "Application load balancer ARN."
  value       = aws_lb.this.arn
}

output "dns_name" {
  description = "AWS-assigned load balancer DNS name; the CNAME target of the public host name."
  value       = aws_lb.this.dns_name
}

output "zone_id" {
  description = "Canonical hosted zone ID of the load balancer."
  value       = aws_lb.this.zone_id
}

output "target_group_arn" {
  description = "Gateway target group ARN."
  value       = aws_lb_target_group.gateway.arn
}

output "https_listener_arn" {
  description = "HTTPS listener ARN."
  value       = aws_lb_listener.https.arn
}

output "security_group_id" {
  description = "Security group of the entry load balancer."
  value       = aws_security_group.alb.id
}

output "web_acl_arn" {
  description = "Web ACL associated with the load balancer."
  value       = aws_wafv2_web_acl.this.arn
}

output "certificate_source" {
  description = "Where the HTTPS listener certificate comes from: supplied (certificate_arn) or self_signed (generated)."
  value       = local.certificate_source
}

output "listener_certificate_arn" {
  description = "ACM certificate ARN used by the HTTPS listener."
  value       = local.listener_certificate_arn
}
