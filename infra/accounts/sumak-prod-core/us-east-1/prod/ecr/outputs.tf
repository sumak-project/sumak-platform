output "repository_arn" {
  description = "PROD identity service ECR repository ARN."
  value       = module.identity_ecr.repository_arn
}

output "repository_url" {
  description = "PROD identity service ECR repository URL."
  value       = module.identity_ecr.repository_url
}

output "config_repository_arn" {
  description = "PROD configuration service ECR repository ARN."
  value       = module.config_ecr.repository_arn
}

output "config_repository_url" {
  description = "PROD configuration service ECR repository URL."
  value       = module.config_ecr.repository_url
}

output "notification_repository_arn" {
  description = "PROD notification-svc ECR repository ARN."
  value       = module.notification_ecr.repository_arn
}

output "notification_repository_url" {
  description = "PROD notification-svc ECR repository URL."
  value       = module.notification_ecr.repository_url
}

output "citizen_profile_repository_arn" {
  description = "PROD citizen-profile-svc ECR repository ARN."
  value       = module.citizen_profile_ecr.repository_arn
}

output "citizen_profile_repository_url" {
  description = "PROD citizen-profile-svc ECR repository URL."
  value       = module.citizen_profile_ecr.repository_url
}
