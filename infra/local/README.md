# Local DEV stack (docker compose)

Local-first DEV per ADR-0009 (SCRUM-206). Synthetic data and throwaway credentials only; no AWS. One broker/one node: a
local demonstration, not HA, not a performance environment. Local results are not evidence for QA or PROD gates.

Requirements: Docker Engine with Compose v2 (validated with Docker 29.10 / Compose 5.8), about 10 GB RAM for all profiles, amd64 (the first build of the Java images takes several minutes), `bash`, `curl`, `openssl`.

## Commands

```bash
cd infra/local
./stack.sh up [profile...]      # creates .env from .env.example if missing, builds, starts, waits for healthy
./stack.sh smoke                # health + functional checks for every running profile; non-zero exit on failure
./stack.sh status | config
./stack.sh down [profile...]    # stop, keep volumes
./stack.sh reset                # stop AND delete volumes (all local data lost)
```

Without arguments all profiles run (including `apps`). Scripts log JSON lines on stderr (`DEBUG` with `LOG_DEBUG=1`, `INFO`, `WARN`, `ERROR`; `lib/log.sh`).
Plain compose also works: `docker compose --env-file .env --profile core --profile messaging up -d --wait`.

## Profiles and host ports (all bound to 127.0.0.1, overridable in `.env`)

| Profile | Services | Ports |
|---|---|---|
| core | PostgreSQL 16 with PostGIS: `sumak_incident_write`, `sumak_geo` (created by the one-shot `spatial-db-init`), `sumak_identity`, `sumak_citizen`, `sumak_notification`, `sumak_config`; each with `<owner>_owner` (NOLOGIN), `_migration`, `_runtime` roles that can connect only to their own DB. Also `gad_external`, a synthetic stand-in for the GAD staff database (see below) | 15432 |
| messaging | Kafka 4.1 KRaft single broker (auto topic creation off), RabbitMQ 4.1 with vhost `dev` | Kafka 19094, AMQP 15672, management 25672 |
| telemetry | OTel Collector, Loki, Tempo, Prometheus, Grafana | OTLP gRPC 14317, OTLP HTTP 14318, collector health 13133, Loki 13100, Tempo 13200, Prometheus 19090, Grafana 13000 |
| identity | Keycloak 26.8.3 + SUMAK providers (image built by `keycloak/Dockerfile`; realm `sumak-dev`, public PKCE client `sumak-local-cli` plus non-PKCE demo client `sumak-dev-cli`, no client secrets), local Microsoft-compatible Active Directory (Samba AD DC 4.17, `ad`, 512 MB cap) with the 30 synthetic staff | Keycloak 18080 (mgmt 19000), LDAPS 10636 |
| automation | n8n (image built from `infra/images/n8n`, workflow `sumak-notify-telegram`), the TLS edge `n8n-edge` (self-signed, pinned by config-svc; SCRUM-230) and the Telegram stub (`integration/n8n/tests/telegram_stub.js`) | n8n 15679, edge 18443, stub 18081 |
| apps | `kafka-topics-init` (one-shot), and per service a one-shot `*-migration` container (migration role) followed by the service (runtime role): identity-svc, config-svc, citizen-profile-svc, notification-svc, incident-svc, geo-svc; plus bff-admin | HTTP/gRPC: identity 18101/19101, config 18102/19102, citizen-profile 18103/19103, notification 18104/19104, incident 18107/19107, geo 18108/19108; bff-admin 18106 |

### GAD staff database stand-in (`gad_external`)

The real GAD keeps its staff in a system we do not own, so locally it is a separate database, not a service and not owned by any service (decision 2026-12-07: no new microservice before the four in progress are finished). The one-shot `gad-external-seed` job (profile `core`, idempotent) creates `gad_external.gad_staff_registry` with 30 synthetic rows: `national_id`, `first_names`, `last_names`. Identification numbers use province code `99`, which does not exist, so none can be a real cédula. `identity-svc` reads it through the read-only role `gad_reader` and, at startup (`SUMAK_IDENTITY_GAD_IMPORT_ON_START`, idempotent), creates one `PRE_REGISTERED` account per row (SCRUM-244). Accounts keep no cédula, only an opaque HMAC reference (`SUMAK_IDENTITY_GAD_REFERENCE_KEY`, local default only), and cannot sign in until the first-login ticket activates them.

First login of staff (SCRUM-246): the `ad` service (profile `identity`; built from `infra/local/ad/`, base image pinned by digest, Samba 4.17.12) provisions a local Active Directory domain (`AD_REALM`, `AD_DOMAIN`, admin password `AD_ADMIN_PASSWORD`) on first start and, idempotently, creates the 30 synthetic staff of `gad_external.gad_staff_registry` in `OU=staff` (names read from the same `seed/gad-external.sql`). `sAMAccountName` = `employeeID` = the `99xxxxxxxx` national id, mail `<id>@sumak.invalid`, initial password `STAFF_INITIAL_PASSWORD` (local only, never a real credential) and `pwdLastSet=0` (AD "must change password at next logon"). Password complexity is off locally only so the synthetic initial password works. The DC generates a self-signed LDAPS certificate at first start into the `ad-tls` volume (private key) and publishes only the public certificate in `ad-trust`, which Keycloak mounts and trusts through `KC_TRUSTSTORE_PATHS` (`AD_TRUSTSTORE_PATHS`); the healthcheck binds over verified LDAPS and is green only when the 30 staff are visible. Keycloak federation `sumak-staff-ad` is an LDAP provider with vendor `ad` over `ldaps://`, `WRITABLE`, `importEnabled`, username `sAMAccountName`, UUID `objectGUID`, mappers for given name, surname and mail plus the "MSAD account controls" mapper, which turns `pwdLastSet=0` into the `UPDATE_PASSWORD` required action. Direct grant for an unchanged user answers `Account is not fully set up`; after the browser-flow password change Keycloak writes the new password to AD over LDAPS (`pwdLastSet` becomes non-zero), so it is never forced twice. `ad-staff-keycloak-seed` only triggers the full sync that imports the 30 users. Limit: Samba, like Windows, keeps accepting the previous password for a short window after a change. `api-gateway` is not implemented yet.

### Local Active Directory vs a real AD (switch = environment only)

This is a local, synthetic stand-in. No real Active Directory or AWS Directory Service is deployed or approved (`pendiente`, GAD). The realm import (`keycloak/sumak-dev-realm.json`) contains no environment-specific literal; to point Keycloak at a real AD (for example AWS Managed Microsoft AD) change only these variables, with no code, realm or compose edit:

| Variable | Local value | Real AD |
|---|---|---|
| `AD_LDAP_URL` | `ldaps://ad:636` | `ldaps://<domain controller or directory DNS>:636` |
| `AD_BIND_DN` | `CN=Administrator,CN=Users,DC=sumak,DC=local` | read/write service account DN |
| `AD_BIND_PASSWORD` | local synthetic secret | secret from the secret store |
| `AD_USERS_DN` | `OU=staff,DC=sumak,DC=local` | staff OU of the real directory |
| `AD_TRUSTSTORE_PATHS` | `/opt/keycloak/ad-trust` (self-signed DC certificate) | PEM file or directory with the directory's CA |

The attribute mapping is the AD standard (`sAMAccountName`, `objectGUID`, `givenName`, `sn`, `mail`, `pwdLastSet`) and does not change. Password writes need LDAPS (AD refuses them on plain LDAP), hence the certificate trust. `AD_REALM`, `AD_DOMAIN`, `AD_ADMIN_PASSWORD`, `AD_HOSTNAME` and `STAFF_*` only configure the local `ad` container and the seed; they do not exist in a real deployment. Reset the local directory with `docker compose --profile identity down` plus removing the `ad-data`, `ad-config`, `ad-tls` and `ad-trust` volumes; an existing Keycloak realm is not re-imported, so delete the `sumak-dev` realm (or the `keycloak-data` volume) to pick up federation changes.

## Application services (`apps` profile, SCRUM-228)

`./stack.sh up` builds each service from `services/<svc>/Dockerfile` (context = repository root; no Gradle needed on the host),
runs its migration container, then starts it. The `apps` profile depends on `core`, `messaging`, `telemetry` and `identity`, so run
it with all profiles (the default) rather than alone. All credentials come from `.env` (copied from `.env.example`): the
`*_MIGRATION_PASSWORD` / `*_RUNTIME_PASSWORD` roles of `postgres/init-owners.sh` and the throwaway `CITIZEN_GRPC_SERVICE_TOKEN` /
`NOTIFICATION_GRPC_SERVICE_TOKEN`. Host ports are overridable in `.env` (see the comments there).

| Service | Wiring |
|---|---|
| identity-svc | Flyway migration as `identity_migration` (`SET ROLE identity_owner`); outbox relay on, Kafka `kafka:9092`; OIDC issuer `http://localhost:18080/realms/sumak-dev`, audience `identity-svc`, JWKS over `keycloak:8080` (HTTP allowed locally only). Admin client `identity-svc-admin` (service account, synthetic secret `IDENTITY_ADMIN_CLIENT_SECRET`, role `manage-users`) is imported with the realm and wired through `IDENTITY_OIDC_ADMIN_*` for session termination; `sumak-local-cli` tokens carry `aud=identity-svc` through an `oidc-audience-mapper`. Logs of all four services leave as OTLP to the Collector (OpenTelemetry logback appender, no Loki SDK) and reach Loki as `service_name` |
| config-svc | `migration` profile; outbox relay on; gRPC target `identity-svc:9090` (plaintext, local only); demo age range 1..120. The signed webhook to n8n is on: it goes to `https://n8n-edge:8443` and pins the certificate `./.tls/n8n-edge.crt` that `stack.sh` generates (SCRUM-230; no domain needed) |
| citizen-profile-svc | `migration` profile; IdentityLinked consumer and outbox relay on; gRPC token from `.env` |
| notification-svc | `migration` profile; gRPC token from `.env`; 768 MB. Signed webhook to n8n through the same TLS edge and pinned certificate as config-svc (`NOTIFICATION_N8N_WEBHOOK_URL`, `NOTIFICATION_N8N_WEBHOOK_CREDENTIAL`, `NOTIFICATION_N8N_WEBHOOK_HMAC_KEY` reuse `SUMAK_NOTIFY_WEBHOOK_*`, `NOTIFICATION_N8N_PINNED_CERT_PATH=/etc/sumak/tls/n8n-edge.crt`). Kafka consumer: `NOTIFICATION_KAFKA_BOOTSTRAP_SERVERS=kafka:9092`, `NOTIFICATION_KAFKA_TOPICS` (identity restricted, citizen-profile restricted, config rule published, incident status changed), dead letters in `NOTIFICATION_KAFKA_DLQ_TOPIC=dev.sumak.notification.dlq.v1`. Keycloak login/logout poller: `NOTIFICATION_KEYCLOAK_BASE_URL=http://keycloak:8080`, `_REALM=sumak-dev`, `_CLIENT_ID=notification-svc-events`, `_CLIENT_SECRET` (synthetic, `.env`), `_ALLOW_HTTP=true` (local only). Locally the poller logs in as the master-realm user `notification-events` (`NOTIFICATION_KEYCLOAK_USER_NAME`/`_PASSWORD`, created by the one-shot `keycloak-events-init`) because Keycloak 26 answers 401 to service-account tokens on the admin events API. Starts after `kafka-topics-init` and `n8n-edge` |

Kafka topics are created by `kafka-topics-init` (auto creation is off): `dev.sumak.identity.restricted.v1`,
`dev.sumak.citizen_profile.restricted.v1`, `dev.sumak.citizen-profile.dlq.v1`, `dev.sumak.notification.dlq.v1`, `dev.sumak.notification.restricted.v1`, `sumak.config.configuration-rule-published.v1`, and the incident topics listed below
(derived from `KafkaEventPublisher`/`KafkaTopics` in the services). Each service exports OTLP only to `otel-collector:4317`
(`OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_SERVICE_NAME`, `OTEL_TRACES_SAMPLER_ARG=1.0`, `SUMAK_ENV=dev`). Application logs are JSON on
stdout (`docker compose logs <svc>`); they are not shipped to Loki locally because the services export traces only.
Healthchecks call `/health/ready`; each service container is limited to 640 MB. `smoke.sh` checks health, gRPC port, applied Flyway migrations, topics and
traces in Tempo for identity, config and citizen-profile (notification-svc emits spans only on gRPC calls, so it is not required to have traces).

## Citizen incident flow (SCRUM-341)

App -> `bff-admin` GraphQL -> `incident-svc` / `geo-svc` gRPC -> Kafka -> `notification-svc`. `incident-svc` holds the command and query modules (ADR-0014); the query module has no implementation yet and
the stack runs both profiles in one process.

```bash
cd infra/local && TELEGRAM_MODE=stub ./stack.sh up && ./stack.sh smoke
# app in the browser (http://localhost:8081), from the repository root; sign in as 9999999901 / DEMO_USER_PASSWORD
SUMAK_REALM=sumak-dev SUMAK_KEYCLOAK_TARGET=http://127.0.0.1:18080 SUMAK_GATEWAY_TARGET=http://127.0.0.1:18106 \
  scripts/dev/demo-ui.sh mobile
```

- Topics (prefix `dev.`): `sumak.incident.incident-reported.v1` and `sumak.geo.incident-reported.dlq.v1` carry the GPS point and
  keep it 24 h; `sumak.geo.location-validated.v1`, `location-rejected.v1`, `sumak.incident.incident-status-changed.v1` and
  `sumak.incident.location-result.dlq.v1`. No topic ACLs locally, so the "restricted" consumers are not enforced.
- Parishes are **synthetic** (`GEO_FLYWAY_LOCATIONS` in `.env`): invented rectangles, latitude -0.02..0.12, longitude
  -78.32..-78.17. A report from anywhere else is `REJECTED`; set a location override in the browser (for example 0.05, -78.275).
- Service tokens (`INCIDENT_GRPC_SERVICE_TOKEN`, `GEO_GRPC_SERVICE_TOKEN`) come from `.env`; `bff-admin` sends the same values.
- An existing `.env` gets the new keys on the next `./stack.sh up`; the existing PostgreSQL volume is kept.

## Budget and works (SCRUM-367)

bff-admin (GraphQL) -> `budget-svc` / `works-svc` gRPC (the caller token is forwarded and identity-svc authorizes it, no service token) -> Kafka funds saga.
`business-db-init` (idempotent, also on an existing volume) creates `sumak_budget_write` and `sumak_works_write` with `<owner>_owner`, `_migration` and `_runtime` roles.
`dynamodb-local` plus the one-shot `dynamodb-init` provide the budget read-model table `sumak_budget_read` (key `PK`/`SK`; in QA the Terraform root `infra/accounts/sumak-qa/us-east-1/qa/dynamodb`, plan only until approved).
Host ports: budget HTTP/gRPC 18109/19109, works 18110/19110, DynamoDB Local 18000.
`media-svc` (SCRUM-374): database `sumak_media` (`business-db-init`), LocalStack S3 (`localstack`, port 14566, dummy credentials) with the bucket `sumak-local-media` created by `media-bucket-init`, Kafka topics `sumak.media.<event>.v1`; HTTP/gRPC 18111/19111. `MEDIA_EXPIRY_ENABLED` is off unless set.

`registry-svc` (SCRUM-396): database `sumak_registry` (`business-db-init`, roles `registry_owner/_migration/_runtime`), no Kafka. The HMAC pepper is a throwaway synthetic secret `sumak/local/registry/pepper` created in LocalStack Secrets Manager by `registry-pepper-init`; `REGISTRY_GRPC_SERVICE_TOKEN` and `REGISTRY_IMPORT_SERVICE_TOKEN` are local-only values from `.env.example`. HTTP/gRPC 18112/19112. Smoke: health, migration, role isolation, `CheckEligibility` DENY for an unknown document, and Unauthenticated without credential.

`vote-eligibility-svc` (SCRUM-400): database `sumak_vote_eligibility` (`business-db-init`, roles `vote_eligibility_owner/_migration/_runtime`), no Kafka (the service emits no event yet); `VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN` is a local-only value from `.env.example`. HTTP/gRPC 18113/19113. Smoke: health, migration, role isolation, `CreateVoteProcess` refused with Unauthenticated without credential and accepted with it.

`engagement-svc` (SCRUM-440, ADR-0026): database `sumak_engagement` (`business-db-init`, roles `engagement_owner/_migration/_runtime`), administrator-authored news; no Kafka (events stay PENDING in the outbox). `ENGAGEMENT_GRPC_SERVICE_TOKEN` is a local-only value from `.env.example`; bff-admin is the only caller (`BFF_ADMIN_ENGAGEMENT_GRPC_*`). HTTP/gRPC 18116/19116. The synthetic news seed loads only with `ENGAGEMENT_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed` (set in `.env.example`; never QA or PROD). Smoke: health, migration, role isolation.

`vote-ballot-svc` (the urna, SCRUM-404): database `sumak_vote_ballot` (roles `ballot_owner/_migration/_runtime`), no Kafka. Per ADR-0008 its compose service has no `OTEL_*` variable, no `otel-collector` dependency and does not use the shared telemetry environment (it refuses to start if one is injected); logs carry `correlation_id` only. `BALLOT_GRPC_SERVICE_TOKEN` is a local-only value from `.env.example`. HTTP/gRPC 18114/19114. Smoke: health, migration, role isolation, `InstallBallotSnapshot` refused with Unauthenticated without credential and accepted with it.

`vote-tally-svc` (SCRUM-404): database `sumak_vote_tally` (roles `vote_tally_owner/_migration/_runtime`), no Kafka, shared OTel environment. `VOTE_TALLY_GRPC_SERVICE_TOKEN` is a local-only value from `.env.example`. HTTP/gRPC 18115/19115. Smoke: health, migration, role isolation, `RegisterTallyRun` refused with Unauthenticated without credential and creating a PENDING run with it.

Consumer flags, OFF by default in every environment (compose defaults `false`; QA never sets them):

| Flag | Service | Effect when `true` |
|---|---|---|
| `BUDGET_FUNDS_KAFKA_ENABLED` | budget-svc | consumes `sumak.works.payment-voucher-registered.v1`, answers FundsReserved/FundsRejected through the outbox |
| `WORKS_FUNDS_KAFKA_ENABLED` | works-svc | consumes `sumak.budget.funds-reserved.v1` / `funds-rejected.v1` and updates the payment voucher |
| `BUDGET_READ_ENABLED` and `BUDGET_READ_KAFKA_ENABLED` | budget-svc | DynamoDB read model and the BudgetPublished projection |

Local roles: the admin seed (`seed/local-admins-identity.sql`) grants both local admins `SUPER_ADMINISTRATOR` and `WORKS_AND_FINANCE_ADMINISTRATOR` (GLOBAL, idempotent), so works and budget calls through bff-admin work without manual SQL.

## Where the patterns are wired

- Logging: services write JSON (`AGENTS.md`); the Collector's own logs are JSON (`otel/collector.yaml`, `service.telemetry.logs`); scripts use `lib/log.sh`.
- Observability (ADR-0008): services export OTLP only to `otel-collector:4317` (gRPC) / `:4318` (HTTP). Backends are configured only in `otel/collector.yaml` (traces -> Tempo, logs -> Loki via OTLP, all signals -> debug). `grafana/provisioning/datasources/` links Loki `trace_id` to Tempo. Metrics (SCRUM-267): services export Micrometer metrics as OTLP/HTTP to `otel-collector:4318` (`OTEL_EXPORTER_OTLP_METRICS_ENDPOINT`), the Collector exposes them on :8889 and Prometheus scrapes it; Grafana has a Prometheus datasource. The urna must keep OTel as a no-op and never point at the Collector.
- Resilience (`sumak-resilience`, SCRUM-214): lives in each service; the stack only supplies the dependencies to exercise it (Kafka DLQ topics, RabbitMQ vhost `dev` for delivery tasks, isolated DBs for the outbox/inbox).
- Data isolation: `postgres/init-owners.sh` (one DB and role set per owner, `PUBLIC` connect revoked); smoke verifies cross-owner denial.

## Fresh machine checklist (what git does not carry)

After `git clone` only Docker (compose v2), Python 3, Node 20+ and `setfacl` are needed. These local, git-ignored items must be recreated:

1. `~/.sumak/telegram.json` with `token` and `chat` (the real bot is the default; `TELEGRAM_MODE=stub ./stack.sh up` works offline).
2. `apps/admin-web/.env.local` with the `SUMAK_FIREBASE_*` values (template in `apps/admin-web/.env.example`).
3. The Firebase service-account JSON for FCM, readable by uid 10001 (`setfacl -m u:10001:r <file>`).
4. `./stack.sh up` creates `infra/local/.env` and the throwaway TLS certificate itself.
5. `admin-web` is not part of the compose stack: `cd apps/admin-web && npm install && npm run dev` (http://localhost:5173).

## Reset, secrets and limits

`./stack.sh reset` removes every named volume. `.env` is git-ignored; its values are throwaway local placeholders. Never copy values or data
from QA/PROD. The CloudWatch/X-Ray exporters are not defined here; QA/PROD Collector deployment is SCRUM-193. Collector and Tempo images have no shell,
so their readiness is checked by `smoke.sh` from the host rather than a container healthcheck.
Validation: `python3 -m unittest tests.test_local_compose_stack` (static checks plus `docker compose config` when Docker exists).

## Login notifications and Telegram messages (local demo)

- Realm `sumak-dev` records `LOGIN`, `LOGOUT` and `LOGIN_ERROR` events (kept 24 h). The confidential service-account client `notification-svc-events` (secret `NOTIFICATION_KEYCLOAK_CLIENT_SECRET`) has only the `realm-management` roles `view-events` and `view-users`. The realm is imported on first start only: to pick up these changes on an existing stack run `./stack.sh reset` (drops local volumes).
- Both notification fixtures use `DEMO_USER_PASSWORD` from `.env`. Only `9999999901` has the `CITIZEN` realm role for mobile (`sumak-dev-cli`); `demo-ciudadano-2` remains a negative control. The existing `sumak-local-cli` still supports PKCE and local smoke checks.
- Link a phone and chat to a recipient (gRPC, token `NOTIFICATION_GRPC_SERVICE_TOKEN`): `grpcurl -plaintext -import-path contracts/protobuf -proto notification/v1/notification_service.proto -H "authorization: Bearer $NOTIFICATION_GRPC_SERVICE_TOKEN" -d '{"recipientRef":"<uuid>","phoneE164":"+593999000001","chatId":"123456789","commandId":"<uuid>"}' 127.0.0.1:19104 sumak.notification.v1.NotificationService/LinkTelegramDestination`. With the local stub any digits work as a chat id; a real bot needs the user to have started the chat.
- See the Telegram messages: the stub records every call, including its `chat_id`: `curl -s http://127.0.0.1:18081/calls`. Per-user routing is checked by `smoke.sh` (skipped with a WARN while `LinkTelegramDestination` is not implemented, and in real mode).

### Connect with Telegram, stub and real bot

Flow: `CreateTelegramLink` (gRPC) returns `https://t.me/<bot>?start=<token>`; the user presses Start; n8n relays it, signed, to
notification-svc (`:8081/internal/telegram/link`, published on `127.0.0.1:18105` for smoke only), which links the chat and sends the
welcome through n8n. Secrets `SUMAK_TELEGRAM_LINK_CREDENTIAL`/`_HMAC_KEY` are throwaway values in `.env` (`stack.sh` appends them to an
older `.env`). Details: `integration/n8n/README.md`.

- Offline stub (`TELEGRAM_MODE=stub ./stack.sh up`, only for the full `smoke.sh` Telegram checks): the stub cannot push inbound updates, so `smoke.sh` calls `CreateTelegramLink`, replays the
  signed completion with curl (also checks a bad signature `401`, an idempotent retry `200` and another chat `404`), asserts the stub received
  the welcome for that chat id and that a Kafka domain event then reaches the same chat. The bot username is `SumakLocalBot`.
- Real bot (default, plain `./stack.sh up`): reads `token` and `chat` from `~/.sumak/telegram.json`, writes them to the git-ignored
  `.env` (never printed), sets `TELEGRAM_API_BASE_URL=https://api.telegram.org`, `NOTIFICATION_TELEGRAM_BOT_USERNAME=sumak_platform_bot` and
  `SUMAK_TELEGRAM_POLLING=true`, and calls `deleteWebhook` (a registered webhook makes `getUpdates` fail with 409). n8n then polls
  `getUpdates` every 5 seconds, so no public URL is needed. Only `TELEGRAM_MODE=stub` switches to the stub. The stub-based smoke checks
  are skipped in real mode (the stub receives nothing). Real messages go to the chat of that file; to link another chat use the deep link.
- Honest limits: polling steals updates from any other consumer of the same bot token (use a dedicated test bot); QA/PROD use the push variant
  described in the n8n README, which is not implemented yet.

### Web administration against the local stack

`bff-admin` (GraphQL, `http://127.0.0.1:18106/graphql`) runs in the `apps` profile. One-shot seeds create two synthetic administrators
(Keycloak user id = `identity_account` id = token `sub`; role `SUPER_ADMINISTRATOR`): cedula `1710034065` (Lenin) and `1710034073` (Maria),
password `sumak123` (`LOCAL_ADMIN_PASSWORD`; local only). Run the web with the local variables of `apps/admin-web/.env.example`
(`npm run dev`, http://localhost:5173). After the first login a "Conecta Telegram" window appears while the account is not connected;
pressing the button opens the bot with a deep link and the welcome greets that account by its first name. Tokens are issued for `http://localhost:18080`,
so use `localhost` (not `127.0.0.1`) when calling the BFF with a token from Keycloak directly.

### Local URLs

| What | URL |
|---|---|
| Keycloak | http://127.0.0.1:18080 (realm `sumak-dev`) |
| bff-admin GraphQL / admin web (Vite) | http://127.0.0.1:18106/graphql / http://localhost:5173 |
| n8n | http://127.0.0.1:15679 |
| n8n TLS edge | https://localhost:18443 (pin `./.tls/n8n-edge.crt`) |
| Telegram stub calls | http://127.0.0.1:18081/calls |
| notification-svc Telegram link completion (signed, smoke only) | http://127.0.0.1:18105/internal/telegram/link |
| identity / config / citizen-profile / notification HTTP | http://127.0.0.1:18101 / 18102 / 18103 / 18104 (`/health/ready`) |
| gRPC (same order) | 127.0.0.1:19101 / 19102 / 19103 / 19104 |
| incident-command / geo HTTP and gRPC | http://127.0.0.1:18107 / 18108 (`/health/ready`), 127.0.0.1:19107 / 19108 |
| Grafana / Loki / Tempo / Prometheus | http://127.0.0.1:13000 / 13100 / 13200 / 19090 |
| RabbitMQ management | http://127.0.0.1:25672 |
| Kafka (host) | 127.0.0.1:19094 |

Real FCM push (SCRUM-250): set `NOTIFICATION_FCM_CREDENTIAL_HOST_FILE` in `.env` to the Firebase service-account JSON (outside the repo, never committed) and recreate `notification-svc`; the file is mounted read-only at `/etc/sumak/fcm/credential.json` and `NOTIFICATION_FCM_CREDENTIAL_FILE` is derived from it. The container user is uid 10001, so the file must be readable by it; keep mode 600 and grant only that user with `setfacl -m u:10001:r <file>` (otherwise the credential is unreadable and push is skipped). Unset: no push is sent and nothing changes. Web push (SCRUM-258): admin-web registers the browser through bff-admin (`registerMyDevice`/`revokeMyDevice`). Manual check: put the `SUMAK_FIREBASE_*` values in `apps/admin-web/.env.local` (see `.env.example`; the web `apiKey` and the VAPID public key come from the Firebase console), run `npm run dev` in `apps/admin-web`, sign in, press "Activar avisos en este navegador" and accept the browser prompt; the chip "Avisos del navegador activados" confirms the registration. Trigger a notification event (for example another sign-in of the same user); `notification-svc` logs the FCM delivery attempt without the token. Without the service-account file the delivery is skipped. Logout revokes the device (best effort). Browser push needs `localhost` or HTTPS.

Bring-up robustness (SCRUM-259): `./stack.sh up` removes the finished one-shot jobs (every `*-migration` and `keycloak-events-init`) before `compose up`, so each run executes the migrations before their service (`depends_on: service_completed_successfully`) and re-applies the master-realm user `notification-events` (view-events/view-users, idempotent) after Keycloak is (re)created; images rebuilt under the same tag no longer leave a stale schema. Keycloak mounts the parent `../keycloak/themes` (not `themes/sumak`) so replacing the theme directory with git does not leave an empty mount. `./stack.sh smoke` fails if the login page does not reference the `sumak` theme or if notification-svc logged `KEYCLOAK_UNAVAILABLE` in the last minute. After recreating only Keycloak, recreate notification-svc too (`docker compose --profile apps up -d --force-recreate notification-svc`) so its cached admin token is dropped.

Single admin session (SCRUM-261): administrators of admin-web (`SUMAK_CLIENT_ID`, local `sumak-local-cli`, override `ADMIN_WEB_CLIENT_ID` in `.env`) may hold one session. Keycloak is built from `keycloak/Dockerfile` (official image plus the authenticator jar from `infra/keycloak/session-spi`); the one-shot `keycloak-session-flow-init` (re-run by every `./stack.sh up`, idempotent, no reset needed for an existing realm) creates the browser flow `sumak-admin-browser` and binds it to that client only. A second sign-in of the same administrator shows the SUMAK confirmation page (Continuar ends the other session, Cancelar keeps it); `./stack.sh smoke` checks both answers with two real PKCE sign-ins. The ended session raises a `LOGOUT` event with `reason=session_replaced`, which notification-svc turns into the notice "Tu sesion se cerro porque iniciaste sesion en otro dispositivo" (Telegram/FCM/in-app). Details and the QA/PROD rollout notes: `infra/keycloak/session-spi/README.md`. After recreating only Keycloak, rerun the one-shot (`./stack.sh up` does) and recreate notification-svc.
