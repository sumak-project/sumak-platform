# Local DEV stack (docker compose)

Local-first DEV per ADR-0009 (SCRUM-206). Synthetic data and throwaway credentials only; no AWS. One broker/one node: a
local demonstration, not HA, not a performance environment. Local results are not evidence for QA or PROD gates.

Requirements: Docker Engine with Compose v2 (validated with Docker 29.10 / Compose 5.8), about 8 GB RAM for all profiles (the first build of the four Java images takes several minutes), `bash`, `curl`, `openssl`.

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
| core | PostgreSQL 16: `sumak_identity`, `sumak_citizen`, `sumak_notification`, `sumak_config`; each with `<owner>_owner` (NOLOGIN), `_migration`, `_runtime` roles that can connect only to their own DB | 15432 |
| messaging | Kafka 4.1 KRaft single broker (auto topic creation off), RabbitMQ 4.1 with vhost `dev` | Kafka 19094, AMQP 15672, management 25672 |
| telemetry | OTel Collector, Loki, Tempo, Grafana | OTLP gRPC 14317, OTLP HTTP 14318, collector health 13133, Loki 13100, Tempo 13200, Grafana 13000 |
| identity | Keycloak 26.8.2 (realm `sumak-dev`, public client `sumak-local-cli`, no secrets), OpenLDAP with 2 synthetic staff entries (no passwords) | Keycloak 18080 (mgmt 19000), LDAP 10389 |
| automation | n8n (image built from `infra/images/n8n`, workflow `sumak-notify-telegram`), the TLS edge `n8n-edge` (self-signed, pinned by config-svc; SCRUM-230) and the Telegram stub (`integration/n8n/tests/telegram_stub.js`) | n8n 15679, edge 18443, stub 18081 |
| apps | `kafka-topics-init` (one-shot), and per service a one-shot `*-migration` container (migration role) followed by the service (runtime role): identity-svc, config-svc, citizen-profile-svc, notification-svc | HTTP/gRPC: identity 18101/19101, config 18102/19102, citizen-profile 18103/19103, notification 18104/19104 |

Keycloak LDAP federation and Keycloak/LDAP details belong to SCRUM-205. `api-gateway` and `bff-admin` are not implemented yet.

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
| notification-svc | `migration` profile; gRPC token from `.env`; no Kafka consumers/outbox exist yet |

Kafka topics are created by `kafka-topics-init` (auto creation is off): `dev.sumak.identity.restricted.v1`,
`dev.sumak.citizen_profile.restricted.v1`, `dev.sumak.citizen-profile.dlq.v1`, `sumak.config.configuration-rule-published.v1`
(derived from `KafkaEventPublisher`/`KafkaTopics` in the services). Each service exports OTLP only to `otel-collector:4317`
(`OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_SERVICE_NAME`, `OTEL_TRACES_SAMPLER_ARG=1.0`, `SUMAK_ENV=dev`). Application logs are JSON on
stdout (`docker compose logs <svc>`); they are not shipped to Loki locally because the services export traces only.
Healthchecks call `/health/ready`; each service container is limited to 640 MB. `smoke.sh` checks health, gRPC port, applied Flyway migrations, topics and
traces in Tempo for identity, config and citizen-profile (notification-svc emits spans only on gRPC calls, so it is not required to have traces).

## Where the patterns are wired

- Logging: services write JSON (`AGENTS.md`); the Collector's own logs are JSON (`otel/collector.yaml`, `service.telemetry.logs`); scripts use `lib/log.sh`.
- Observability (ADR-0008): services export OTLP only to `otel-collector:4317` (gRPC) / `:4318` (HTTP). Backends are configured only in `otel/collector.yaml` (traces -> Tempo, logs -> Loki via OTLP, all signals -> debug). `grafana/provisioning/datasources/` links Loki `trace_id` to Tempo. Metrics are debug-only locally; a metrics backend is a Collector change. The urna must keep OTel as a no-op and never point at the Collector.
- Resilience (`sumak-resilience`, SCRUM-214): lives in each service; the stack only supplies the dependencies to exercise it (Kafka DLQ topics, RabbitMQ vhost `dev` for delivery tasks, isolated DBs for the outbox/inbox).
- Data isolation: `postgres/init-owners.sh` (one DB and role set per owner, `PUBLIC` connect revoked); smoke verifies cross-owner denial.

## Reset, secrets and limits

`./stack.sh reset` removes every named volume. `.env` is git-ignored; its values are throwaway local placeholders. Never copy values or data
from QA/PROD. The CloudWatch/X-Ray exporters are not defined here; QA/PROD Collector deployment is SCRUM-193. Collector and Tempo images have no shell,
so their readiness is checked by `smoke.sh` from the host rather than a container healthcheck.
Validation: `python3 -m unittest tests.test_local_compose_stack` (static checks plus `docker compose config` when Docker exists).
