# QA n8n connectivity

Private path from the QA application subnets (account `183172833766`) to the
shared non-production n8n instance (account `772355916718`), which serves
`/hooks/v1/qa/notify-telegram`. Same resources as the
[DEV connectivity root](../../../../../sumak-dev/us-east-1/dev/n8n-connectivity/README.md):
VPC peering, `/32` route to the instance, return routes and a Route 53 private
zone for the webhook host name. Scoped exception:
[n8n deployment notes](../../../../../../../integration/n8n/DEPLOY_DEV.md).

```bash
terraform init && terraform plan
```

Both profiles (`sumak-qa`, `sumak-dev-integration`) are required. Apply again
after replacing the n8n instance.
