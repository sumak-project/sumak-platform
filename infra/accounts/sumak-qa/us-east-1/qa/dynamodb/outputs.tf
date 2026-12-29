output "budget_read_table_name" {
  description = "QA budget read-model DynamoDB table name (BUDGET_READ_DYNAMODB_TABLE)."
  value       = aws_dynamodb_table.budget_read.name
}

output "budget_read_table_arn" {
  description = "QA budget read-model DynamoDB table ARN."
  value       = aws_dynamodb_table.budget_read.arn
}
