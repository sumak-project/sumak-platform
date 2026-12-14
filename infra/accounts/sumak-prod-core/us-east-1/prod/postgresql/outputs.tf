output "endpoint" {
  description = "Private PostgreSQL endpoint."
  value       = module.private_postgresql.endpoint
}

output "port" {
  description = "PostgreSQL listener port."
  value       = module.private_postgresql.port
}

output "owner_secret_arns" {
  description = "Credential placeholder secret ARNs for the migration and runtime roles of the identity, config, and citizen database owners."
  value       = module.private_postgresql.owner_secret_arns
}

output "master_user_secret_arn" {
  description = "AWS-managed master credential secret."
  value       = module.private_postgresql.master_user_secret_arn
  sensitive   = true
}
