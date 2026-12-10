output "alb_arn" {
  description = "DEV entry load balancer ARN."
  value       = module.alb.arn
}

output "alb_dns_name" {
  description = "DEV CNAME target of the public host name."
  value       = module.alb.dns_name
}

output "target_group_arn" {
  description = "DEV gateway target group ARN."
  value       = module.alb.target_group_arn
}

output "https_listener_arn" {
  description = "DEV HTTPS listener ARN."
  value       = module.alb.https_listener_arn
}

output "alb_security_group_id" {
  description = "DEV entry load balancer security group."
  value       = module.alb.security_group_id
}

output "web_acl_arn" {
  description = "DEV web ACL ARN."
  value       = module.alb.web_acl_arn
}
