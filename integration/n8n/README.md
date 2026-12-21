# n8n notification workflow (Sprint 1 reduced flow)

## Current environment topology (SCRUM-291 / ADR-0021)

The shared DEV/QA host documented in earlier SCRUM-154 deployment evidence is
superseded. Each deployed environment owns an independent n8n host/runtime,
database, credentials, webhook, and Telegram bot. DEV uses its dedicated local
stack or the existing dedicated dev-integration host; QA and PROD use their
own account-local runtimes. PROD activation configuration is in scope, but no
live AWS operation is authorized or evidenced here (`NOT_RUN`).

The `up` CLI sends a signed synthetic `UP_COMPLETED`
notification (`occurredAt`, destination alias `SPRINT1_TEST_CHAT`) as its
final phase. The alias resolves to the environment's test-chat ID from SSM.
The notification endpoint is the discovered Elastic IP of the instance tagged
for that environment, addressed using HTTPS `sslip.io`. A `SENT` response
must match the notification; reconcile any `UNKNOWN` manually before
`--only notify`. Secrets are injected through `/run` tmpfs from the six
environment SSM parameters and must not be persisted or placed in a deployment
`.env` file. See [RUNBOOK.md](RUNBOOK.md) and [DEPLOY_DEV.md](DEPLOY_DEV.md).

Design recorded by SCRUM-114. Contract:
[`notify-telegram-v1.openapi.yaml`](../../contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml).
The workflow export (SCRUM-150, SCRUM-106) is verified locally against a stub Telegram API.
Historical delivery evidence is in [DEPLOY_DEV.md](DEPLOY_DEV.md).
The configuration sender is SCRUM-151 in
`services/config-svc`. Operations: [RUNBOOK.md](RUNBOOK.md).

## Run locally

Requires Docker with Compose and Python 3. From `integration/n8n/`:

1. Use the local Compose harness with synthetic stub values only. Inject
   `SUMAK_NOTIFY_WEBHOOK_CREDENTIAL` and `SUMAK_NOTIFY_WEBHOOK_HMAC_KEY` as distinct variables.
2. Inject stub `TELEGRAM_BOT_TOKEN`, `SUMAK_TELEGRAM_TEST_CHAT_ID` and
   `TELEGRAM_API_BASE_URL` for the test receiver. For actual delivery use the
   SSM-backed deployment; never put bot or webhook secrets in `.env`.
3. `docker compose up -d`, then wait until `docker compose logs n8n` shows `Editor is now
   accessible`.
4. `python3 scripts/send_test.py` sends one synthetic notification. Expect `200` with
   `"outcome":"SENT"` and one message in the chat. Repeating it with
   `--delivery-id <id from the response>` answers `"duplicate":true` and sends nothing.
5. `docker compose down` stops it; add `-v` to also delete the dedup records and n8n data.

The webhook is `http://127.0.0.1:5679/hooks/v1/notify-telegram` (`N8N_PORT` changes the port). This
is plain HTTP on loopback for local use. The sender accepts only HTTPS, so it never calls this
compose setup directly; it goes through a TLS edge (below).

## HTTPS without a domain (SCRUM-230)

The sender always requires HTTPS, but the address may be an IP or a CNAME with no public CA:

| Mode | Where | Certificate | Sender setting |
| --- | --- | --- | --- |
| `selfsigned` | local stack, QA/PROD before a domain exists | self-signed, SAN = the IP or CNAME, 2 years | `SUMAK_NOTIFY_WEBHOOK_TRUSTED_CERT_FILE` = PEM of that certificate (public part only) |
| `acme` | a real domain | Let's Encrypt | leave the setting empty: public authorities are used |

- Local: `infra/local/stack.sh` creates `.tls/n8n-edge.{crt,key}` (git-ignored) and the `n8n-edge` nginx serves
  `https://n8n-edge:8443`. config-svc pins the certificate and sends to it; `stack.sh smoke` checks the route.
- Deployed: `infra/modules/n8n-host` variable `tls_mode` (`acme` default, `selfsigned`). In `selfsigned` mode the
  host uses the Elastic IP, creates the certificate at first boot, and `N8N_NGINX_SITE` selects
  `deploy/default.selfsigned.conf.template`. Publish `/opt/sumak/n8n/tls/n8n-edge.crt` (never the key) as the
  environment's pinned-certificate value and mount it in config-svc.
- When the domain arrives: set `tls_mode = "acme"`, point the sender URL to the domain and empty the pinned
  certificate setting. No code change and no new image. Switching `tls_mode` replaces the user data, so it
  needs a Terraform apply with explicit approval.
- Pinning checks the certificate and the host name in its SAN. If the Elastic IP changes the certificate must be
  recreated, so use a stable address (Elastic IP or a load balancer name). Rotate by publishing the new
  certificate before the old one expires.

The container imports [the export](workflows/sumak-notify-telegram.json) on every start, so editor
changes are overwritten. To import into another n8n 2.49.8, import the file, publish the workflow
and set the environment variables of `docker-compose.yml`.

## Verification

`python3 integration/n8n/tests/e2e_local.py` (from the repository root) starts a throwaway project
on free ports with a stub Telegram API and removes it afterwards. It covers authentication, replay,
size and schema rejection, the rendered message, duplicates and conflicts, outcome classification,
the enforced Telegram timeout, concurrent duplicates, persistence across a restart, an unresolvable
Telegram host and recovery, secrets in logs and removal of execution data.
`python3 -m unittest tests.test_n8n_workflow` checks the export without Docker.

## Architecture gate (temporary, SCRUM-175)

Project owner decision of 2026-11-30: the n8n Architecture gate is defined over this reduced flow
only, as a temporary measure. It is not a waiver and does not certify the documented full design.
SCRUM-176 (next sprint) removes the reduced flow, including the `api-gateway` login notifier,
builds notification-svc and the queued flow, and replaces this gate.

From the repository root (Python 3, Node.js, Java 21; Docker for the Java integration tests):

```bash
python3 -m unittest -v tests.test_n8n_architecture tests.test_n8n_workflow tests.test_n8n_environments
./gradlew :services:config-svc:check :platform:api-gateway:check
```

Both commands must exit 0. Pull request CI runs the Python modules on every pull request to `dev`,
and Gradle checks only for the components a pull request changes.

| Rule | Checked |
| --- | --- |
| n8n only sends notifications | Node types and counts, no node credentials, `crypto` and `fs` only, no network call in code, one POST to `sendMessage` on the Telegram base address, allowlisted n8n settings and credential type |
| Services use n8n through isolated components | Webhook settings and headers only in the config-svc outbound adapter and the gateway `notification` package; port implemented; delivery on its own thread (config-svc) or asynchronous (gateway); ArchUnit keeps the config-svc core free of adapters |
| Authenticated and bounded | The export's verification code, run under Node.js, rejects unsigned, altered, stale, replayed and wrong-secret requests; exact acyclic node graph; no node retry; timeouts at most 10 s; config-svc at most 3 attempts in 5 minutes |
| No stored secrets or executions | Empty pinned and static data, secrets only as environment references, execution saving off (with `test_n8n_workflow`) |
| Own storage, closed editor | Deployed n8n uses only its compose PostgreSQL, port 5678 on loopback, proxy forwards two POST routes (`test_n8n_environments`), security group admits 80 and 443 |

Each rule in `tests/test_n8n_architecture.py` is also run against a broken copy to show it fails.
Limits:

- Static checks of tracked files. The code and Java rules are text patterns that catch ordinary
  changes, not deliberate obfuscation.
- Nothing inspects a running host: edits made in the n8n editor, host drift and IAM access are not
  covered.
- "Telegram only" describes the configuration. Network egress on the host is open on TCP 443 to any
  address (SCRUM-164), and the local compose file allows another base address for the test stub.
- The gate result for a commit still has to be recorded as promotion evidence.

## Implementation notes and known gaps

- Image built from `infra/images/n8n` (upstream `n8nio/n8n:2.49.9`, pinned by digest), without npm
  and the server copy of `markdown-it` 13.
- Replay and dedup records are files under `/home/node/.n8n/sumak-notify`, created atomically. This
  assumes one n8n instance on that volume. Nonces are kept 900 s; delivery records are not purged.
- The workflow needs `N8N_BLOCK_ENV_ACCESS_IN_NODE=false` and
  `NODE_FUNCTION_ALLOW_BUILTIN=crypto,fs`, so anyone who can edit workflows there can read its
  environment and files. Run nothing else on that instance.
- Execution data is not saved. n8n still writes it during the run; the compose settings delete it
  within about a minute.
- The HTTP Request node enforces a 5000 ms Telegram timeout and has no internal retry. Its export
  contains environment-variable names only, never the Telegram token. Execution data is disabled and
  removed; logs and delivery records exclude the token. A timeout or any unrecognised result is
  `UNKNOWN` and is never resent.
- Known permanent and pre-send transient errors are classified from n8n's sanitized node error.
- The workflow does not rate limit, so it never answers 429 itself.
- **Deviation:** n8n parses the body before the workflow runs. Unparseable JSON gets n8n's own 422
  response, before authentication and not the contract's 400. It never reaches Telegram, and the
  sender does not retry either status. The 4096-byte limit is applied after n8n reads the body.

## Flow and actors

| Hop | From -> to | Idempotency key |
| --- | --- | --- |
| 1 | Committed `ConfigurationRulePublished` (config-svc outbox) -> sender adapter in `services/config-svc` | `eventId` |
| 2 | Sender adapter -> n8n webhook | `deliveryId` |
| 3 | n8n -> Telegram Bot API (HTTPS) -> test chat | `deliveryId` dedup record in n8n-owned storage; Telegram offers none |

The table describes the configuration trigger; the other trigger is the
[login notification](#login-notification-scrum-169). The adapter belongs to
config-svc and reads only its own data. n8n never calls back into SUMAK and
never queries a domain database, so the flow cannot loop.

`deliveryId` is the name-based UUID (Java `UUID.nameUUIDFromBytes`) of the UTF-8
string `<eventId>|<destinationRef>|TELEGRAM`.

Field mapping from the event: `ruleCode` -> `variables.ruleCode`, `version` ->
`variables.ruleVersion`, `effectiveFrom` -> `variables.effectiveFrom`.
Parameter values, actor data, free text and chat ids are never sent.

## Login notification (SCRUM-169)

`api-gateway` reports that someone logged in. Actors: Keycloak answers the token
operation with `200` -> gateway sender (`platform/api-gateway`, package
`notification`) -> n8n webhook of the same environment -> test chat.

- A token refresh also answers `200`, so it is reported too. Rejected requests
  are not.
- Payload: `templateCode` `LOGIN_SUCCEEDED` and `variables.occurredAt` only. No
  user name, subject, token, client address or request value is read or sent.
- `deliveryId` is random per login.
- Best effort: one asynchronous attempt, no retry, at most one notification per
  5 s per gateway replica (`GATEWAY_LOGIN_NOTIFICATION_MIN_INTERVAL`); logins in
  between are not reported. A failure never changes or delays the token response
  and is only logged by a fixed reason.
- Same headers, signature, replay and deduplication rules as below. Settings:
  the `SUMAK_NOTIFY_WEBHOOK_URL`, `_CREDENTIAL` and `_HMAC_KEY` names; unset
  sends nothing.

This is a scoped exception, in addition to the one below: the documented flow
sends notifications through notification-svc and a queue, not from the edge. It
is no audit or security log. Delete it when notification-svc owns login events.

## Authentication and replay

- `X-Sumak-Credential`: machine credential shared by sender and n8n.
- `X-Sumak-Signature`: `v1=` + lowercase hex HMAC-SHA256 of the raw body bytes,
  with a key different from the credential. `sentAt` and `nonce` are inside the
  signed body. Compare in constant time.
- Accept `sentAt` within 300 seconds of receiver time, in either direction.
- Reject a nonce already seen; keep nonces for at least 600 seconds.
- Body limit: 4096 bytes. HTTPS only.
- Verify size, credential, signature, time and nonce before parsing variables or
  calling Telegram.

## Idempotency and outcomes

The receiver stores `deliveryId`, a digest of `destinationRef`, `templateCode`
and `variables` (not `sentAt` or `nonce`), and the state. It records
`IN_PROGRESS` before calling Telegram.

| Telegram call result | Stored state and response | Same `deliveryId` again |
| --- | --- | --- |
| Confirmed message | `SENT`, 200 | 200 `SENT`, `duplicate: true`, no send |
| Permanent rejection | `FAILED`, 200 | 200 `FAILED`, no send |
| Rate limit, or failure before the request left n8n | `RETRY`, 503 | Sends again |
| Timeout, lost connection or 5xx after sending | `UNKNOWN`, 200 | 200 `UNKNOWN`, no send |
| Still running | `IN_PROGRESS`, 202 | 202, no send |

A record left `IN_PROGRESS` for more than 60 seconds becomes `UNKNOWN`. A
different digest for a known `deliveryId` returns 409. `UNKNOWN` is reconciled
by a person looking at the test chat; it is never resent automatically.

## Retry bounds

- Sender -> n8n: at most 3 attempts, connect timeout 2 s, response timeout 10 s,
  backoff 2 s then 8 s with +/-20% jitter, maximum delivery age 5 minutes.
- Retry on network error, timeout, 202, 429, 502, 503 and 504, with the same
  `deliveryId` and a new `sentAt`, `nonce` and signature. Do not retry 400, 401,
  403, 404, 409, 413 or 422.
- n8n -> Telegram: one HTTP Request call per accepted request, timeout 5 s, no internal retry.
- Exhausted attempts: the sender records `FAILED` when the last response proves
  nothing was sent (429 or `RETRY`), otherwise `UNKNOWN`, with a reason code.
- Delivery failure never fails or rolls back the configuration change.

## Templates

`CONFIG_RULE_PUBLISHED` and `LOGIN_SUCCEEDED` (synthetic test messages, no other
text):

```text
[SUMAK <environment>] Rule {ruleCode} version {ruleVersion} published. Effective from {effectiveFrom}.
[SUMAK <environment>] Someone logged in at {occurredAt}.
```

Contract 1.2.0 adds Spanish per-user templates for notification-svc:
`IDENTITY_LINKED`, `ROLE_ASSIGNMENT_CHANGED`, `ACCOUNT_SUSPENDED`,
`PROFILE_COMPLETED`, `PROFILE_UPDATED`, `CONSENT_CHANGED` and
`LOGOUT_SUCCEEDED`. Contract 1.4.0 adds `SESSION_REPLACED` (SCRUM-261: "Tu sesión se cerró porque iniciaste sesión en otro dispositivo."). Contract 1.6.0 adds `INCIDENT_STATUS_CHANGED` (SCRUM-338: "Tu reporte de incidente fue actualizado."). Each takes `occurredAt` (required) and an optional `status`
(`^[A-Z_]{1,32}$`); the variable allowlist of the whole workflow is `occurredAt`,
`status`, `ruleCode`, `ruleVersion` and `effectiveFrom`. Values are HTML-escaped
(`parse_mode` HTML).

## Per-recipient routing (contract 1.2.0)

The body may carry an optional `chatId` (string, `^-?[0-9]{5,20}$`), accepted only
with `destinationRef` `RECIPIENT_CHAT`; the message then goes to that chat.
`RECIPIENT_CHAT` without `chatId` and `SPRINT1_TEST_CHAT` keep sending to
`SUMAK_TELEGRAM_TEST_CHAT_ID`; `SPRINT1_TEST_CHAT` with a `chatId` is `422`. The
chat id is never logged or stored: the delivery record keeps only a digest of the
request that includes a SHA-256 of the chat id, so the same `deliveryId` with
another chat is `409`. Locally the stub Telegram API exposes the chat id of every
call on `GET /calls`.

## Connect with Telegram (contract 1.3.0, notification-svc)

A user links their own chat from the platform: notification-svc issues `https://t.me/<bot>?start=<token>`
(gRPC `CreateTelegramLink`), the user opens it and presses Start, and the second export
[sumak-telegram-link](workflows/sumak-telegram-link.json) relays `/start <token>` to notification-svc.
notification-svc then sends the welcome through the first workflow with the new template
`TELEGRAM_WELCOME` (variable `name`, 1 to 64 letters, digits, spaces and `.,'-`; the only text without the
`[SUMAK <environment>]` prefix): "Hola {name}, te saluda Sumak desde la plataforma. A partir de ahora te
informare aqui de todo lo que ocurra con tu cuenta."

The link workflow has no credentials and no webhook:

- `Every 5 seconds` -> `Next offset` -> `Get updates` (Telegram `getUpdates`, `timeout` 0, only `message`)
  -> `Plan updates` -> `Link?`. The offset lives in workflow static data. `Plan updates` keeps only private
  chats and `/start`, with or without a payload matching `^[A-Za-z0-9_-]{16,64}$`; it signs
  `{token, chatId}` with `SUMAK_TELEGRAM_LINK_HMAC_KEY`; with a missing or reused secret it signs nothing.
- `Complete link` POSTs the exact signed bytes (raw JSON) to `SUMAK_TELEGRAM_LINK_URL` with
  `X-Sumak-Credential` (`SUMAK_TELEGRAM_LINK_CREDENTIAL`) and `X-Sumak-Signature`. Any answer other than
  `200` replies "El enlace no es valido o expiro" (with accents in the workflow); a plain `/start` replies
  how to connect from the platform. Chat ids and tokens are not stored or logged (executions are not saved).
- It is published only when `SUMAK_TELEGRAM_POLLING=true` (`start.sh`), because the local Telegram stub has
  no `getUpdates`. `getUpdates` fails with `409` while a webhook is registered: `infra/local/stack.sh` calls
  `deleteWebhook` in real mode. Polling needs no public URL, so it works on a laptop.
- QA and PROD have a public HTTPS n8n, so they can use the push variant instead: replace `Every 5 seconds`,
  `Next offset` and `Get updates` with a Telegram Trigger (or a Webhook node that checks the
  `X-Telegram-Bot-Api-Secret-Token` header registered with `setWebhook`), feed the update to the same
  `Plan updates` logic and keep the rest.

### QA path (SCRUM-305)

QA uses the same polling workflow. `deploy/start.sh` publishes it only when the host has
`/sumak/qa/n8n/telegram-link-url`, which the QA n8n Terraform root creates together with an internal NLB
([n8n-link-path](../../infra/modules/n8n-link-path/main.tf)): n8n security group -> NLB `8081` -> NodePort
`30481` -> notification-svc. Nothing is public; the request is plain HTTP inside the VPC, authenticated by
credential and HMAC signature. `./sumak apply qa` generates `telegram-link-credential` and
`telegram-link-hmac-key` in SSM; `./sumak deploy qa` injects them and needs
`NOTIFICATION_TELEGRAM_BOT_USERNAME` (public bot username of that environment). The bot must have no webhook
and no other poller (a local stack in real mode, for example), or `getUpdates` answers `409` or loses updates.
PROD and DEV have no link path.

A running host is updated in place (instance, database and proxy are kept):

```bash
aws s3 cp s3://<state-bucket>/us-east-1/qa/n8n/terraform.tfstate - \
  | jq -r .outputs.bootstrap_script.value \
  | python3 scripts/qa/n8n_link_update.py > host-update.sh
aws ssm send-command --instance-ids <n8n-instance-id> --document-name AWS-RunShellScript \
  --parameters "$(jq -n --arg c "echo $(base64 -w0 host-update.sh) | base64 -d | bash" '{commands:[$c]}')"
```

Names (all secrets only from the environment): `SUMAK_TELEGRAM_LINK_URL` (notification-svc internal
endpoint, port 8081), `SUMAK_TELEGRAM_LINK_CREDENTIAL`, `SUMAK_TELEGRAM_LINK_HMAC_KEY` (must differ; notification-svc
calls them `NOTIFICATION_TELEGRAM_INBOUND_CREDENTIAL` and `_SECRET`), `SUMAK_TELEGRAM_POLLING`.

## Per-environment configuration

DEV, QA and PROD each use different values. Only names are tracked.

| Name | Used by | Secret |
| --- | --- | --- |
| `SUMAK_NOTIFY_WEBHOOK_ENABLED` (default `false`) | sender | no |
| `SUMAK_NOTIFY_WEBHOOK_URL` | sender | treat as sensitive; never log the full URL |
| `SUMAK_NOTIFY_WEBHOOK_CREDENTIAL` | sender, n8n | yes |
| `SUMAK_NOTIFY_WEBHOOK_HMAC_KEY` | sender, n8n | yes |
| `TELEGRAM_BOT_TOKEN` | n8n credential | yes |
| `SUMAK_TELEGRAM_TEST_CHAT_ID` | n8n | yes |
| `SUMAK_ENVIRONMENT` (default `LOCAL`) | n8n, message text | no |
| `SUMAK_NOTIFY_STATE_DIR` (optional) | n8n | no |
| `TELEGRAM_API_BASE_URL` (default Telegram) | local compose credential | no |

## Scoped exception and deferred items

This flow departs from `docs/07_Integraciones/02_n8n_campo_y_Telegram_detalle.md`
and the delivery task in `docs/11_Contratos/01_Comunicacion_y_eventos.md`. It is
limited to a synthetic message to a team-owned test chat.

Deferred, not implemented:

- notification-svc, the inbox and the dispatch worker;
- the `DeliveryRequested` / `notification.deliver` RabbitMQ task (the names stay
  reserved; this flow publishes no alias);
- consent, opt-in, chat binding and destination revocation, including the
  unresolved opt-in rule for emergency alerts. No consent is implied: only the
  test chat may be a destination;
- signed outcome callbacks, dead-letter queue and automated reconciliation;
- the `IncidentStatusChanged` trigger and the field-ingest workflow.

DEV reachability from the service account uses the private path of
[n8n-connectivity](../../infra/accounts/sumak-dev/us-east-1/dev/n8n-connectivity/README.md).

## Decisions made for this design

The documents do not fix these; they are Sprint 1 choices pending review: the
producer event and sender module, the two headers and HMAC scheme, the 300 s
window and size limit, `destinationRef` values, the template, response codes and
retry bounds (3 attempts follows the candidate limit in the documents).
