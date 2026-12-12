module "n8n" {
  source = "../../../../../modules/n8n-host"

  environment      = "QA"
  name_prefix      = "sumak-qa-n8n"
  activate_service = true
}

output "webhook_url" {
  value = module.n8n.webhook_url
}

output "instance_id" {
  value = module.n8n.instance_id
}

output "bootstrap_script" {
  value = module.n8n.bootstrap_script
}
