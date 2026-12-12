# ADR-0021: One n8n instance per environment

Accepted 2026-12-11 · [SCRUM-291](https://sumak-project.atlassian.net/browse/SCRUM-291)

The SCRUM-154 exception separated webhook paths but let one editor and process
access two environments' secrets. Retire that exception. Follow
[ADR-0013](ADR-0013-learner-lab-account-topology-5-plus-5.md): DEV runs locally
or on its dedicated integration host; QA and PROD each run their own instance.
Use the currently registered single-account roots until the target account
split is assigned. Never fall back to another environment's runtime.

Share the reviewed [workflow export](../../integration/n8n/workflows/sumak-notify-telegram.json)
and image digests only. Each instance owns its host, editor, database, replay
and delivery state, TLS endpoint, bot and SSM parameters. Independent hosts
cost more and require separate rotation, but limit credential exposure and
let an environment be rebuilt without interrupting another.

The `up` hook sends a signed, synthetic `UP_COMPLETED` event to the test
alias only. This operational notification bypasses no end-user consent flow:
it carries no user data and cannot select a recipient. The delivery UUID is
also the correlation ID. Only a matching `SENT` completes the phase; reconcile
ambiguous outcomes before issuing a new delivery.

See the [runbook](../../integration/n8n/RUNBOOK.md) for migration and
[webhook contract](../../contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml)
for validation. Terraform activation is desired configuration. Applying it,
retiring the old host and verifying live delivery are `NOT_RUN`.
