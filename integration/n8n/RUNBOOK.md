# n8n notification runbook (DEV)

Scope: the reduced flow of [README.md](README.md). Synthetic data and the team
test chat only. Resources and deployment: [DEPLOY_DEV.md](DEPLOY_DEV.md).

Use the `sumak-dev-integration` profile for n8n and `sumak-dev` for the sender.
Check the account with STS first. Never print Parameter Store or Secret values.

## Check health

| Check | How | Expected |
| --- | --- | --- |
| Containers | SSM command `docker ps` | `postgres` healthy, `n8n` and `caddy` up |
| Public surface | `GET /` on the webhook host | 404 |
| Authentication | unsigned `POST` to the webhook with a JSON body | 401 |
| Sender | `kubectl logs -n sumak-dev deploy/config-svc` filtered by `notification` | latest delivery `SENT` |

## Restart

```sh
aws ssm send-command --profile sumak-dev-integration --region us-east-1 \
  --instance-ids <instance-id> --document-name AWS-RunShellScript \
  --parameters 'commands=sudo systemctl restart sumak-n8n.service'
```

Dedup and replay records are on the instance volume and survive a restart.
Replacing the instance deletes them and changes its private address: apply the
`n8n-connectivity` root again.

## Failed or unknown deliveries

The sender records one `idempotency_record` row per event (scope
`notify-webhook`) and logs the reason code. A delivery failure never rolls back
the configuration change, and nothing is resent automatically after the bounded
attempts. There is no dead-letter queue.

| State or reason | Action |
| --- | --- |
| `UNKNOWN` | Look at the test chat for the rule and version. |
| `FAILED` | Nothing was sent. Fix the cause. |
| `NETWORK_ERROR` | Check containers, the peering routes and the private DNS record. |
| 401 | Sender and n8n secrets differ: redeploy config and restart n8n. |

To send again a notification known not to have arrived, publish a new revision.

## Rotate secrets

- Telegram token or chat id: `scripts/set_dev_telegram_secrets.py`.
- Webhook credential or HMAC key: overwrite the two `/sumak/dev/n8n/webhook-*`
  parameters without echoing them, restart n8n, then redeploy config with
  `NOTIFY_WEBHOOK_URL` (see the [DEV handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md)).
  Deliveries fail with 401 between both steps.
- A leaked bot token must also be revoked in `@BotFather`.

## Disable

Redeploy config without `NOTIFY_WEBHOOK_URL` to stop the sender. Only events at
most 5 minutes old are sent, so enabling it later does not replay history.
