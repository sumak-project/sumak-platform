module "n8n" {
  source = "../../../../../modules/n8n-host"

  environment             = "PROD"
  name_prefix             = "sumak-prod-n8n"
  additional_environments = []
  activate_service        = false
}
