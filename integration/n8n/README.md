# n8n notification workflow (Sprint 1 reduced flow)

Design recorded by SCRUM-114. Contract:
[`notify-telegram-v1.openapi.yaml`](../../contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml).
The workflow export (SCRUM-150, SCRUM-106) is verified locally against a stub Telegram API. The DEV
deployment and real delivery are recorded in [DEPLOY_DEV.md](DEPLOY_DEV.md); QA and PROD are
`NOT_RUN`. No credential is stored in the repository. The sender is SCRUM-151 in
`services/config-svc`. Operations: [RUNBOOK.md](RUNBOOK.md).

## Run locally

Requires Docker with Compose and Python 3. From `integration/n8n/`:

1. `python3 scripts/init_env.py` creates the ignored `.env` with new webhook secrets.
2. In `.env`, set `TELEGRAM_BOT_TOKEN` (create a test bot with `@BotFather`) and
   `SUMAK_TELEGRAM_TEST_CHAT_ID`. Send the bot a message first; the chat id is `message.chat.id` in
   the response of the Bot API method `getUpdates`. Use only a team-owned test chat.
3. `docker compose up -d`, then wait until `docker compose logs n8n` shows `Editor is now
   accessible`.
4. `python3 scripts/send_test.py` sends one synthetic notification. Expect `200` with
   `"outcome":"SENT"` and one message in the chat. Repeating it with
   `--delivery-id <id from the response>` answers `"duplicate":true` and sends nothing.
5. `docker compose down` stops it; add `-v` to also delete the dedup records and n8n data.

The webhook is `http://127.0.0.1:5679/hooks/v1/notify-telegram` (`N8N_PORT` changes the port). This
is plain HTTP on loopback for local use. The sender accepts only HTTPS, so it cannot call this
compose setup; a deployment needs a trusted TLS endpoint in front of n8n.

The container imports [the export](workflows/sumak-notify-telegram.json) and the Telegram credential
`SUMAK Telegram test bot` on every start, so editor changes are overwritten. To import into another
n8n 2.49.8, create a Telegram credential, import the file, select the credential in the Telegram
node, publish the workflow and set the environment variables of `docker-compose.yml`.

## Verification

`python3 integration/n8n/tests/e2e_local.py` (from the repository root) starts a throwaway project
on free ports with a stub Telegram API and removes it afterwards. It covers authentication, replay,
size and schema rejection, the rendered message, duplicates and conflicts, outcome classification,
concurrent duplicates, persistence across a restart, an unresolvable Telegram host and recovery,
secrets in logs and removal of execution data. `python3 -m unittest tests.test_n8n_workflow` checks
the export without Docker.

## Implementation notes and known gaps

- Image `n8nio/n8n:2.49.8`, pinned by digest.
- Replay and dedup records are files under `/home/node/.n8n/sumak-notify`, created atomically. This
  assumes one n8n instance on that volume. Nonces are kept 900 s; delivery records are not purged.
- The workflow needs `N8N_BLOCK_ENV_ACCESS_IN_NODE=false` and
  `NODE_FUNCTION_ALLOW_BUILTIN=crypto,fs`, so anyone who can edit workflows there can read its
  environment and files. Run nothing else on that instance.
- Execution data is not saved. n8n still writes it during the run; the compose settings delete it
  within about a minute.
- **Gap:** the 5 s timeout for the Telegram call is not enforced, because the Telegram node has no
  timeout option. A hanging call leaves the delivery `IN_PROGRESS`, read as `UNKNOWN` after 60 s.
- **Gap:** the Telegram node reports no HTTP status, so outcomes are classified from the error text.
  Anything unrecognised is `UNKNOWN` and never resent.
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

`ConfigurationRulePublished` is the only trigger. The adapter belongs to
config-svc and reads only its own data. n8n never calls back into SUMAK and
never queries a domain database, so the flow cannot loop.

`deliveryId` is the name-based UUID (Java `UUID.nameUUIDFromBytes`) of the UTF-8
string `<eventId>|<destinationRef>|TELEGRAM`.

Field mapping from the event: `ruleCode` -> `variables.ruleCode`, `version` ->
`variables.ruleVersion`, `effectiveFrom` -> `variables.effectiveFrom`.
Parameter values, actor data, free text and chat ids are never sent.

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
- n8n -> Telegram: one call per accepted request, timeout 5 s, no internal retry.
- Exhausted attempts: the sender records `FAILED` when the last response proves
  nothing was sent (429 or `RETRY`), otherwise `UNKNOWN`, with a reason code.
- Delivery failure never fails or rolls back the configuration change.

## Template

`CONFIG_RULE_PUBLISHED` (synthetic test message, no other text):

```text
[SUMAK <environment>] Rule {ruleCode} version {ruleVersion} published. Effective from {effectiveFrom}.
```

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
