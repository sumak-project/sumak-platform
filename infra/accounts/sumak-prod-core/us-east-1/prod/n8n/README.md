# PROD n8n host (infrastructure only)

Recorded exception (SCRUM-155): the documented account `sumak-prod-integration` is
unavailable, so the PROD host is in `sumak-prod-core`, in its default VPC, apart
from the application VPC. Definition:
[`infra/modules/n8n-host`](../../../../../../modules/n8n-host).

`activate_service = false`: Docker and the files are installed, the service is not
enabled, no workflow is imported or published, no `/sumak/prod/n8n` parameter
exists, and nothing connects it to the application VPC. The Elastic IP and the
instance are billed. Public TCP 80/443 are open with nothing listening.

Activation (`NOT_RUN`, needs the PROD go-ahead and `JuanGuevara90`): create the
parameters with `bootstrap_dev_ssm_secrets.py --environment prod`, set the
Telegram values with `set_dev_telegram_secrets.py --environment prod`, then enable
`sumak-n8n.service`; add a connectivity root for the sender.

```bash
terraform init && terraform plan
```
