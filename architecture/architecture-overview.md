# SUMAK architecture overview (decisions of 2026-12-07)

Consolidated reference for the architecture session of 2026-12-06 and 2026-12-07. It indexes the decisions, the assumptions, the open decisions and the documentation changes. Detail and justification live in the ADRs. Evidence language: `propuesto`, `pendiente`, `NOT_RUN`, `TARGET_UNVERIFIED` and a documented blocker are not `PASS` or implementation. Nothing here is deployed or measured.

## 1. Decision index

| ADR | Title | Status |
|---|---|---|
| ADR-0012 | Two-layer architecture: professional target (Layer 1) and Learner Lab deployment (Layer 2) | Accepted |
| ADR-0013 | Learner Lab account topology: 5 domain accounts in QA and 5 in PROD, same shape | Accepted (layout, parity); sub-items Proposed |
| ADR-0014 | Budget, works and incident: command and query in one service each (22 to 19 services) | Accepted; numbers Proposed |
| ADR-0015 | Environment parity, topology as configuration, verification and promotion | Accepted (principles); numbers Proposed |
| ADR-0016 | Replicate reference data by events instead of synchronous calls | Proposed |
| ADR-0017 | Runtime engineering standards | Proposed |

Earlier ADRs unchanged: 0001 to 0011 (ADR-0009 local DEV and ADR-0008 OpenTelemetry remain in force).

## 2. Decisions taken by the user (2026-12-06 and 2026-12-07)

1. DEV is 100 percent local (no AWS account for DEV). All 10 AWS accounts are for QA and PROD.
2. QA never has the same resources as PROD (PROD has more replicas and capacity); QA has the same shape as PROD.
3. Design target is about 100,000 concurrent users, but no capacity is claimed without measurement.
4. Budget, works and incident each run command and query in one microservice; if problems appear, split incident first.
5. Two-layer architecture (target design plus Learner Lab adaptation) with every difference recorded as an exception.
6. Same topology in QA and PROD: five domain accounts each (`edge`, `identity`, `civic`, `ballot`, `integration`).
7. A separate n8n per environment (QA and PROD) with its own database, Telegram bot and secrets.
8. Document all of this in the ADRs, in `docs/` (source of truth) and in Confluence, with Jira links.

## 3. Layer 1: professional target (ADR-0012)

Accounts: `management`, `security`, `log-archive`, `shared-services`, `sumak-qa`, `sumak-perf`, `sumak-prod`, `sumak-dr` (8; 6 in the minimal variant). Domains are namespaces inside `sumak-qa` and `sumak-prod`: `edge`, `identity`, `civic`, `ballot`, `integration`; `ballot` has its own node group, RDS instances and KMS key. Capacity for 100,000 is a calculation until measured in `sumak-perf`.

## 4. Layer 2: Learner Lab placement (ADR-0013)

Same layout in `sumak-qa-<domain>` and `sumak-prod-<domain>`.

| Account | Services | Platform and infrastructure | Databases |
|---|---|---|---|
| `edge` | notification | api-gateway, bff-mobile, bff-admin, realtime-gateway, Redis, Keycloak | notification, keycloak |
| `identity` | identity, citizen-profile, registry, config, geo, media, vote-eligibility | local Kafka | 7 PostgreSQL |
| `civic` | budget, works, incident, search | local Kafka, OpenSearch | 4 PostgreSQL, 3 DynamoDB read-model tables |
| `ballot` | vote-ballot, vote-tally | local Kafka | 2 PostgreSQL, separate RDS instances |
| `integration` | report, field-ingest, agent, audit, ledger | RabbitMQ, local Kafka, n8n of the environment, 4 Besu validators | 5 PostgreSQL, n8n |

Counts: 19 services (1+7+4+2+5), 19 PostgreSQL service databases (1+7+4+2+5), 4 platform components; vendor databases (`sumak_keycloak`, `sumak_n8n`) outside the 19. Initial node plan and its assumptions: ADR-0013 section 8.

## 5. Assumptions register (nothing below is measured)

| Assumption | Where | Replace by |
|---|---|---|
| `t3.large` nodes, 3 per domain account in PROD, 2 in QA | ADR-0013 | Local benchmark, then load test |
| Memory per pod 0.5 to 1 GiB | working estimate, not in the ADRs as fact | Measured resident memory |
| Projection lag p95 at most 5 s; Kafka retention 7 days | ADR-0014 | User confirmation and measurement |
| Bake window 15 minutes after deploy | ADR-0015 | Alarm baselines |
| Graceful shutdown 30 to 60 s | ADR-0017 | Measurement |
| 100,000 concurrent users (illustrative 6,000 reads/s, 400 commands/s, 50 to 200 votes/s) | `docs/04_Arquitectura/02_Concurrencia_y_votacion.md` L22 | Approved requirement and load test |

## 6. Open decisions

| # | Decision | Owner | Blocks |
|---|---|---|---|
| 1 | Authorize the one-day cross-account connectivity PoC (peering, PrivateLink or NLB with mTLS) | User | ADR-0013 sections 4 and 5; fallback is a `core` account |
| 2 | Map existing account IDs (`qa` 043043557437, `prod-core` 369879349549, six pending) to the new names; role of account 183172833766 (not used) | User | Terraform, secrets |
| 3 | Real AWS for a capacity test, or Learner Lab only | User and instructor | Evidence for the 100,000 target |
| 4 | Approve ADR-0016 (reference-data replication) | User | Contract tickets |
| 5 | Approve ADR-0017 standards and the assumed numbers | User | Tickets |
| 6 | Works map queries: `geo-svc` (PostGIS) or `search-svc` | User | works design |
| 7 | Incident operator queue store: PostgreSQL with indexes or OpenSearch | User | incident design |
| 8 | Does a PostgreSQL read replica satisfy RTO-DATA-01? | User | Fallback of ADR-0014 |
| 9 | Where CI runners and load generators run | User | ADR-0013 exceptions |
| 10 | Confirm HA in-region and DR by restore, and the OpenTelemetry Collector per account | User | ADR-0013 sections 7 and 9 |
| 11 | Event name conflict `ParameterChanged` vs `ConfigurationRulePublished`; `FieldProgressProposed` | Owning ticket | Contracts |
| 12 | Approval of the 100,000 target (no approver documented) | GAD / user | RNF baseline |
| 13 | Redefine the network CIDR plan (`docs/06_AWS/03_Mapa_de_recursos_y_dependencias_por_cuenta.md` "Red por ambiente" still reflects the superseded account list) for ten accounts, with non-overlapping ranges if a peering PoC succeeds | Architect, then user | Terraform networking, PoC |
| 14 | Rewrite the superseded per-account rows and the 22-service table in `docs/06_AWS/01` and `03` (kept visible as superseded in the 2026-12-07 edit) | Architect | Documentation consistency |
| 15 | Placement of the data lake (S3, Glue, Athena) and of the old `prod-data-ledger` and `prod-dr` roles, not covered by ADR-0013 (the docs now say "pendiente de decisión" for the lake and mark `sumak-prod-dr` as no longer planned) | Architect, then user | `docs/06_AWS`, `docs/10_Datos` |
| 16 | Update the remaining historical data files that still show the old service names and accounts: `docs/10_Datos/INVENTARIO_MICROSERVICIOS_BD.csv`, `02_Catalogo_global_150_tablas.md`, `03_DynamoDB_CQRS_accesos_y_indices.md` (module names kept as read-model names), and the requirement files under `docs/01_Producto` (historical source, left unchanged on purpose) | Architect | Documentation consistency |

## 7. Documentation changes (source of truth in `docs/`, ignored by Git, mirrored in Confluence)

Edits record decided items only; Proposed items are labeled as proposals.

| Area | Files | Change |
|---|---|---|
| Catalog | `docs/03_Microservicios/01_Catalogo.md`, service sheets | 22 to 19 services; merged budget, works, incident; counts |
| Architecture | `docs/04_Arquitectura/01_Vistas_y_patrones.md`, `02_Concurrencia_y_votacion.md`, `05_Modelo_de_capacidad_100000_usuarios_y_carga.md`, patterns catalog | CQRS granularity, two layers, parity, capacity status |
| AWS | `docs/06_AWS/01_Cuentas_red_y_capacidad.md`, `02`, `03_Mapa_de_recursos_y_dependencias_por_cuenta.md`, `04_PoC_y_registro_de_decisiones_bloqueantes.md` | Account plan 5+5, per-environment n8n, exceptions, PoC |
| Data | `docs/10_Datos` | Service names, placement, tally database moved to the `ballot` account |
| DevOps | `docs/09_DevOps/02_CI_CD_operacion_observabilidad_y_gestion.md` and operations | Parity and promotion; observability per account |
| Governance | `docs/00_Gobierno` decisions register | Entry for this session and conflict resolutions |
| Contracts | `docs/11_Contratos` | Service names only; no contract change until ADR-0016 is approved |

Confluence (space SUMAK, flat mirror of `docs/`) gets the same edits on the corresponding pages, plus six new pages "ADR-0012 ..." to "ADR-0017 ...".

## 8. Related tickets

Jira project SCRUM (parent epics SCRUM-208, SCRUM-209 and SCRUM-213). One task per concern; the PR for the ADRs closes SCRUM-232.

| Key | Summary | Parent |
|---|---|---|
| SCRUM-232 | docs(architecture): record ADR-0012 to ADR-0017 and the architecture overview | SCRUM-208 |
| SCRUM-233 | chore(infra): run the one-day cross-account connectivity PoC between two Learner Lab accounts (ADR-0013); needs explicit user authorization | SCRUM-208 |
| SCRUM-234 | docs(architecture): rewrite superseded account rows, CIDR plan and remaining historical data files (open decisions 13 to 16) | SCRUM-208 |
| SCRUM-235 | chore(infra): parameterize Terraform for the 5+5 layout and a plan-only Layer 1 target | SCRUM-208 |
| SCRUM-236 | ci(release): qa-to-prod promotion workflow with `prod-promotion-approval`, per-environment values layout and synthetic smoke suite (ADR-0015) | SCRUM-213 |
| SCRUM-237 | refactor(architecture): ArchUnit rules, command/query modules and profile-aware chart for budget-svc, works-svc and incident-svc (ADR-0014) | SCRUM-209 |
| SCRUM-238 | docs(architecture): decide works map queries and the incident operator-queue store (ADR-0014 open decisions A and B) | SCRUM-209 |
| SCRUM-239 | test(perf): first local benchmark with docker stats and k6 (ADR-0013, ADR-0017) | SCRUM-208 |
| SCRUM-240 | chore(n8n): separate n8n per environment for QA and PROD (ADR-0013); relates to SCRUM-176, 164, 225, 230 | SCRUM-208 |
| SCRUM-241 | docs(contracts): resolve ParameterChanged vs ConfigurationRulePublished and define reference-data replication contracts (ADR-0016, proposed) | SCRUM-209 |

Existing promotion tickets named in SCRUM-236: SCRUM-59, 116, 117, 218. Existing load harness named in SCRUM-239: SCRUM-147. SCRUM-233 relates to SCRUM-133.
