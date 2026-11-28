# n8n notification workflow (Sprint 1 reduced flow)

Design recorded by SCRUM-114. Contract:
[`notify-telegram-v1.openapi.yaml`](../../contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml).
No workflow, sender or credential exists yet; runtime evidence is `NOT_RUN`.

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

Also pending: reachability from the service account to the n8n account is
unverified.

## Decisions made for this design

The documents do not fix these; they are Sprint 1 choices pending review: the
producer event and sender module, the two headers and HMAC scheme, the 300 s
window and size limit, `destinationRef` values, the template, response codes and
retry bounds (3 attempts follows the candidate limit in the documents).
