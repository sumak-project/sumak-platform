output "vpc_id" {
  description = "PROD VPC ID."
  value       = module.prod_vpc.vpc_id
}

output "subnet_ids_by_tier" {
  description = "PROD subnet IDs grouped by network tier and availability zone."
  value       = module.prod_vpc.subnet_ids_by_tier
}

output "availability_zone_ids" {
  description = "Physical availability zone IDs used by the PROD VPC."
  value       = module.prod_vpc.availability_zone_ids
}
