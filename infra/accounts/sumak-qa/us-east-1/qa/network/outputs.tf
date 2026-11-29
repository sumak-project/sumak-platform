output "vpc_id" {
  description = "QA VPC ID."
  value       = module.qa_vpc.vpc_id
}

output "subnet_ids_by_tier" {
  description = "QA subnet IDs grouped by network tier and availability zone."
  value       = module.qa_vpc.subnet_ids_by_tier
}

output "availability_zone_ids" {
  description = "Physical availability zone IDs used by the QA VPC."
  value       = module.qa_vpc.availability_zone_ids
}
