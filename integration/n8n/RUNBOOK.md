# n8n notification runbook

Scope: the reduced flow of [README.md](README.md). Synthetic data and the team
test chat only. Resources and deployment: [DEPLOY_DEV.md](DEPLOY_DEV.md).

Use the `sumak-dev-integration` profile for n8n and `sumak-dev` for the sender.
Check the account with STS first. Never print Parameter Store or Secret values.

## Check health

| Check | How | Expected |
| --- | --- | --- |
| Containers | SSM command `docker ps` | `postgres` healthy, `n8n` and `nginx` up |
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

## Accounts per environment

| Environment | n8n account | State |
| --- | --- | --- |
| DEV | `sumak-dev-integration` | deployed |
| QA | `sumak-dev-integration`, same host as DEV ([exception](DEPLOY_DEV.md#dev-and-qa-on-one-instance-scrum-154-scoped-exception)) | deployed; Telegram delivery `NOT_RUN` |
| PROD | documented as `sumak-prod-integration`, which is unavailable; `sumak-prod-core` as a recorded exception | host only; workflow not activated |

## Login notifications

Enable or refresh the gateway sender with `NOTIFY_WEBHOOK_URL=<url of the environment>`
and `scripts/<env>/deploy_<env>_edge.sh api-gateway <digest>`; the secrets are read
from `/sumak/<env>/n8n/`. Later runs keep the Secret `api-gateway-notify`. Disable:
delete that Secret and deploy again. Results are in the gateway log
(`kubectl logs deploy/api-gateway`, filter `login notification`): `status=200` means
n8n answered, not that Telegram delivered.

## Per-user Telegram messages

notification-svc sends `destinationRef` `RECIPIENT_CHAT` with the linked `chatId`
(contract 1.2.0). Re-import the workflow after upgrading (see below) so the new
templates and `chatId` are accepted; a chat id never appears in n8n logs or state
files. A `422 NOT_ALLOWED` on a new template means the old workflow is still active.

## Connect with Telegram

The workflow `sumak-telegram-link` polls Telegram `getUpdates` every 5 seconds (real bot only,
`SUMAK_TELEGRAM_POLLING=true`). Symptoms: Start in the bot gets no answer -> the workflow is not published
(check `SUMAK_TELEGRAM_POLLING`) or a webhook is registered (`getUpdates` answers 409; call `deleteWebhook`).
"El enlace no es valido o expiro" -> the token is unknown, used by another chat or older than 15 minutes
(generate a new link) or the signed call failed (`401`: credential/key mismatch with notification-svc
`NOTIFICATION_TELEGRAM_INBOUND_*`). The welcome is sent by notification-svc through `notify-telegram`; a
missing welcome with a `200` link means the webhook secrets or the pinned certificate of notification-svc.

## Workflow import and export

The container imports [the versioned export](workflows/sumak-notify-telegram.json)
and the Telegram credential on every start, so editor changes are lost. To change
the workflow, export it without credentials or pinned data, replace the file, run
`python3 -m unittest tests.test_n8n_workflow` and the local end-to-end check, and
review it in a pull request. A running instance picks it up only after its copy is
updated (see the deployment notes). Import through this path is exercised on each
start; export from the DEV editor is `NOT_RUN`.

## Backups

No backup of the n8n database, volumes or `encryption-key` parameter exists, and
restore is `NOT_RUN`. The workflow and credential are rebuilt from Git and
Parameter Store. Replacing the volumes loses dedup and replay records. Keep the
encryption key for as long as the volumes it encrypted. Escalate to the project
owner if the instance or its parameters are lost.

## Failed or unknown deliveries

The sender records one `idempotency_record` row per event (scope
`notify-webhook`), including its terminal state and fixed `terminal_reason_code`.
The record contains no URL, secret, payload, chat identifier or remote error
text. A delivery failure never rolls back the configuration change, and nothing
is resent automatically after the bounded attempts. There is no dead-letter queue.

| State or reason | Action |
| --- | --- |
| `UNKNOWN` | Look at the test chat for the rule and version. |
| `FAILED` | Nothing was sent. Fix the cause. |
| `NETWORK_ERROR` | Check containers, the peering routes and the private DNS record. |
| 401 | Sender and n8n secrets differ: redeploy config and restart n8n. |

To send again a notification known not to have arrived, publish a new revision.

## Rotate secrets

- Telegram token or chat id: `scripts/set_dev_telegram_secrets.py` — `NOT_RUN`
  (SCRUM-108).
- Webhook credential or HMAC key: overwrite the two `/sumak/dev/n8n/webhook-*`
  parameters without echoing them, restart n8n, then redeploy config with
   `NOTIFY_WEBHOOK_URL` (see the [DEV handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md)).
   Deliveries fail with 401 between both steps. Rotation procedure execution:
   `NOT_RUN` (SCRUM-108).
- A leaked bot token must also be revoked in `@BotFather` — `NOT_RUN`
  (SCRUM-108).

## Disable

Redeploy config without `NOTIFY_WEBHOOK_URL` to stop the sender — `NOT_RUN`
(SCRUM-108). Only events at most 5 minutes old are sent, so enabling it later
does not replay history.
