output "endpoint" {
  description = "Private PostgreSQL endpoint."
  value       = module.private_postgresql.endpoint
}

output "port" {
  description = "PostgreSQL listener port."
  value       = module.private_postgresql.port
}

output "owner_secret_arns" {
  description = "Credential placeholder secrets for the two database owners."
  value       = module.private_postgresql.owner_secret_arns
}

output "master_user_secret_arn" {
  description = "AWS-managed master credential secret."
  value       = module.private_postgresql.master_user_secret_arn
  sensitive   = true
}

output "registry_pepper_secret_name" {
  description = "Name of the registry-svc pepper secret (REGISTRY_PEPPER_SECRET_ID); the value is not exported."
  value       = aws_secretsmanager_secret.registry_pepper.name
}
