# ADR-0017: Runtime engineering standards: deployment, shutdown, pagination, idempotency, dead letters, connection pools, GraphQL limits

- **Record status:** `Proposed` (2026-12-07). Not approved. It consolidates architect proposals; each standard becomes binding when the user approves it and a ticket implements it.
- **Decision date:** 2026-12-07 (proposal)
- **Jira:** SCRUM-232 (https://sumak-project.atlassian.net/browse/SCRUM-232); follow-ups listed in `architecture/architecture-overview.md` section 8
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0003 (resilience), ADR-0008 (OpenTelemetry), ADR-0010 (saga, outbox, idempotency), ADR-0013, ADR-0014, ADR-0015, `AGENTS.md` logging and observability standards
- **Runtime evidence:** none. Every numeric value below is an assumption or an illustrative figure from secondary sources and must be replaced by measurement.

## Context

- The documentation does not define, per service or environment: RAM or CPU per pod, JVM heap, replicas, HPA, connection pool sizes, page size, cache TTLs, circuit-breaker thresholds, graceful-shutdown values, deployment strategy, read replicas or any benchmark (`docs/06_AWS/03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L43; `docs/05_Tecnologias/02_Fichas_de_decision_por_tecnologia.md` L11, L31).
- On 2026-12-07 the engineer's article list was read (15 of 18 URLs were provided; two are Medium member-only and only their introductions were obtained). They are secondary sources (Medium and Towards Dev), not authority; their numbers (a 24 h idempotency TTL, pool size 10, page size 100, 14-day retention, 150 ms to 12 ms) are case studies and are not adopted as facts. Copies and per-article summaries are kept outside the repository by the architect; the URLs are listed in the appendix.
- Quality gate 6 and AGENTS.md forbid claiming capacity without measured evidence.

## Standards proposed

### 1. Deployment

- Rolling update is the default for the services (blue-green doubles compute and does not fit 9 EC2 per account; canary needs traffic splitting not defined in the documentation); feature flags for risky changes; expand/contract migrations. Details in ADR-0015.

### 2. Graceful shutdown (all services, including the platform components and workers)

- On `SIGTERM`: fail readiness, stop accepting work, finish in-flight work within a timeout, flush OpenTelemetry exporters, release resources, exit 0.
- Kafka consumers commit offsets and RabbitMQ consumers acknowledge only after the business write (as in SCRUM-219). No auto-commit.
- `terminationGracePeriodSeconds` starts in a range of 30 to 60 s per service (assumption; Kubernetes default 30 s) and is set by measurement. The `preStop` delay and the load balancer deregistration delay are set together with it (values to test).
- The outbox relay and the urna writes finish or reject cleanly, never half written. WebSocket and GraphQL-subscription closing and client reconnection need an explicit path.
- A forced kill is logged as `ERROR` with an `error_code`; the shutdown is logged with `operation=shutdown` and `duration_ms` (AGENTS.md logging standard).
- Quality gate: one consumer service and one HTTP/GraphQL service get a shutdown test.

### 3. Pagination

- Cursor (Relay) pagination by default for GraphQL connections; opaque cursors made of a sort key and an identifier, backed by indexes; no national identity number or internal identifier inside a cursor. Offset only for small administrative lists with a size cap. Default and maximum page sizes are set by measurement.

### 4. Idempotency

- Aligned with ADR-0010: every write command carries a client UUID idempotency key; the key, a hash of the request and the response are stored in the owning service's database in the same transaction as the command; reuse with a different request hash is rejected; keys are scoped per actor; the retention per operation is decided per operation (a 24 h figure from an article is not adopted).

### 5. Dead-letter queues

- Retries with backoff first; one retry topic and one dead-letter destination per consumer group (replay to the main topic is safe only for a single consumer group); each dead-letter destination has an owner, an alert when depth is above zero and a redrive runbook; replay only after the inbox dedupe on `event_id` exists; payloads carry no national identity number, ballots, photos or GPS (an event id, an error code and a redacted reference are stored); the urna has no payload dead-letter queue. Aligns with `docs/11_Contratos/05_Matriz_de_eventos_consumidores_y_reintentos.md`.

### 6. Database connections

- Budget formula per database: sum over services of (maximum pods multiplied by maximum pool size) must stay below the RDS `max_connections` minus a reserve. The `max_connections` value for the chosen instance class is not documented and must be read from the real instance. Because autoscaling is enabled, the maximum pod count (not the current one) is used.
- Separate pools for API, outbox relay, inbox consumers and batch jobs; statement and idle-in-transaction timeouts; pool metrics exported by OpenTelemetry to the Collector. RDS Proxy (documented as conditional) only if the budget is exceeded. `docs/04_Arquitectura/05_Modelo_de_capacidad_100000_usuarios_y_carga.md` L30 already flags Hikari saturation on RDS medium.

### 7. GraphQL and the gateway

- Query depth and cost limits at the gateway (per-request rate limits do not protect against expensive queries); one owner per control: Cloudflare and the web application firewall for edge protection, the gateway for authentication and per-user limits, each service for authorization; at least two gateway replicas, accounted for in the 9-EC2 limit; the gateway hop latency is measured. A single gateway is the default; a per-client BFF needs a demonstrated need (two BFFs already exist in the catalog).

### 8. Messaging and data

- Kafka partitions cap consumer parallelism: partitions per topic are decided before scaling out. Consistency choice per flow (eligibility and tally favor consistency; notifications and counters favor availability) is recorded per flow. Events are thin or fat per topic (ADR-0016). Cache TTLs and invalidation rules are set per resolver family.

### 9. Explicitly not adopted now

- Service mesh (sidecar CPU and memory cost; no benefit shown), event sourcing (ADR-0010 uses outbox and inbox), default per-client BFF, application-level database sharding (conflicts with one database per service).

### 10. Measure first

- A local benchmark on `infra/local` (docker stats and k6) produces the first measured resident memory and throughput per service. It feeds the RAM budget and these standards. It is not evidence for AWS capacity.

## Decision status

All sections: `Proposed`. Nothing here is approved or implemented.

## Challenge and trade-offs

- The standards add engineering work (shutdown tests, dead-letter runbooks, pool budgeting) for one developer; implement them where the risk is highest first (consumers and write paths).
- Several values depend on measurement; adopting a number early gives false confidence. The proposal fixes the method, not the numbers.

## Consequences if approved

- Tickets per standard; a quality-gate addition for shutdown tests; documentation updates in `docs/09_DevOps` and `docs/11_Contratos`.

## Appendix: articles read (secondary sources)

Provided by the engineer on 2026-12-07 (also saved outside the repository): system design for beginners (shivambhadani_), handling tens of millions of requests (towardsdev, partial), idempotency key designs (bhagyarana80), cloud-native fundamentals (derrickryangiggs), 10 cloud-native patterns (goyalarchana17), architecture patterns (cafeio), 6 architecture patterns (kanishks772, partial), 6 API styles (towardsdev), deployment strategies (abhisheksankhyan), pagination offset versus cursor (rifatcse09), connection pooling patterns (artemkhrenov), dead-letter queue strategies (rashadansari), dead-letter queues what and when (danthelion), load balancer versus API gateway (charleyjava), graceful shutdown in distributed systems (jusuftopic). Three of the 18 URLs mentioned earlier (event sourcing, CQRS, S3 pre-signed upload) were not supplied and remain unread.

## Evidence and validation

- Nothing is validated. All tests and gates for these standards are `NOT_RUN`.
