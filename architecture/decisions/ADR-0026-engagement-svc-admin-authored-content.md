# ADR-0026: engagement-svc owns administrator-authored citizen content (news, surveys, meetings)

- **Record status:** `Proposed` (user may revert). Implementation of slice 1 (news) is in SCRUM-440; surveys and meetings are `pendiente`; nothing is deployed to AWS and QA wiring is `NOT_RUN`.
- **Decision date:** 2026-12-31
- **Jira:** SCRUM-440 (https://sumak-project.atlassian.net/browse/SCRUM-440)
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0010 (outbox, inbox, idempotency), ADR-0014 (CQRS modules), ADR-0024 (binding engineering standards)
- **Source documents:** `docs/03_Microservicios/01_Catalogo.md` (M29 news, M33 survey, M34 meeting marked postponed), `docs/10_Datos/` (no table exists for them)

## Context

The citizen app shows news, surveys, and meetings and minutes (actas). Today they are in-memory mocks with i18n keys. The product requirement is that every text a citizen reads is entered by an administrator through the admin web. The 19-service catalog postpones news (M29), surveys (M33) and meetings (M34) out of the MVP, so no service or table owns them, and no existing service can host them without breaking its boundary (config-svc owns parameters and policy; notification-svc owns templates and delivery; works-svc and budget-svc own public works and money).

## Decision

1. Add ONE new service, `services/engagement-svc`, with its own PostgreSQL database `sumak_engagement`, that owns the three content families: news (slice 1), surveys and meetings with minutes (later slices). It follows the platform standards: hexagonal layout, transactional outbox, inbox, idempotency keys, CQRS split, internal gRPC, JSON logs and OpenTelemetry over OTLP.
2. Clients reach it only through bff-admin GraphQL (`contracts/graphql/engagement-v1.graphqls`). Citizens read PUBLISHED content; every mutation passes an `EngagementAdminGate` in bff-admin (super administrator or social communication and citizen participation role with GLOBAL scope). The service trusts only the bff-admin service credential.
3. Content is bilingual-capable: Spanish text is required and Kichwa is optional per field (clients fall back to Spanish). Text lives in typed `*_es` and `*_ki` columns, not in i18n keys.
4. Synthetic seed data (the content the mobile mock shows) lives in an opt-in Flyway location `db/seed` and is never configured for PROD, as in geo-svc, budget-svc and vote-eligibility-svc.

## Consequences

- Positive: a clear owner for admin-authored content with one deployment and one database instead of three; no ownership violation in existing services; surveys and meetings reuse the same outbox, gate, seed and GraphQL conventions.
- Negative: the catalog count changes from 19 to 20 services and from 19 to 20 PostgreSQL databases; one more pod and database to run, which costs QA credits (one small pod, no new infrastructure type); `docs/` and Confluence need an update once the user approves this ADR.
- Risk: a "content" service can grow into a catch-all. Boundary: it owns only citizen-facing, administrator-authored content; votes, money, incidents and notifications delivery stay with their owners. Survey answers (per-citizen) will be decided in the surveys slice with anonymity in mind.

## Alternatives rejected

| Alternative | Reason rejected |
|---|---|
| Three services (news, survey, meeting) as the catalog implies | Three pods, databases and pipelines for low-volume CRUD content; same conventions repeated three times; more QA cost |
| Store content in config-svc | config-svc owns parameters and policy with its own audit and rule versioning; free-form content breaks that boundary |
| Store content in notification-svc | It owns templates and delivery channels, not publishable articles or surveys |
| Keep content in the mobile app (i18n) | Administrators could not change it; contradicts the requirement |
