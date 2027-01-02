provider "aws" {
  region              = "us-east-1"
  profile             = "sumak-qa"
  allowed_account_ids = ["772355916718"]

  default_tags {
    tags = {
      Environment = "qa"
      ManagedBy   = "Terraform"
      Project     = "SUMAK"
      Stack       = "ecr"
    }
  }
}

module "identity_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/identity-svc"

  tags = {
    Artifact    = "identity-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "config_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/config-svc"

  tags = {
    Artifact    = "config-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "notification_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/notification-svc"

  tags = {
    Artifact    = "notification-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "citizen_profile_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/citizen-profile-svc"

  tags = {
    Artifact    = "citizen-profile-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "incident_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/incident-svc"

  tags = {
    Artifact    = "incident-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "geo_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/geo-svc"

  tags = {
    Artifact    = "geo-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "works_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/works-svc"

  tags = {
    Artifact    = "works-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "media_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/media-svc"

  tags = {
    Artifact    = "media-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "budget_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/budget-svc"

  tags = {
    Artifact    = "budget-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "registry_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/registry-svc"

  tags = {
    Artifact    = "registry-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "vote_ballot_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/vote-ballot-svc"

  tags = {
    Artifact    = "vote-ballot-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "vote_eligibility_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/vote-eligibility-svc"

  tags = {
    Artifact    = "vote-eligibility-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "vote_tally_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/vote-tally-svc"

  tags = {
    Artifact    = "vote-tally-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}

module "engagement_ecr" {
  source = "../../../../../modules/ecr-repository"

  repository_name = "sumak/qa/engagement-svc"

  tags = {
    Artifact    = "engagement-svc"
    Environment = "qa"
    Project     = "SUMAK"
  }
}
