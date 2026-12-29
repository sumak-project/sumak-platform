# Budget read model (ADR-0014, SCRUM-363 projection): plan only. `terraform apply` needs explicit human approval and the
# root is intentionally not in the `sumak up` root list. Key schema matches DynamoBudgetReadModel (PK, SK strings).
provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["868979453998"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "dynamodb"
    }
  }
}

resource "aws_dynamodb_table" "budget_read" {
  name         = "sumak_budget_read"
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "PK"
  range_key    = "SK"

  attribute {
    name = "PK"
    type = "S"
  }

  attribute {
    name = "SK"
    type = "S"
  }

  point_in_time_recovery {
    enabled = true
  }

  server_side_encryption {
    enabled = true
  }

  tags = {
    Artifact    = "budget-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}
