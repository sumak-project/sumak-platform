# ADR-0013: Learner Lab account topology: 5 domain accounts in QA and 5 in PROD, same shape

- **Record status:** `Accepted` for the layout and the parity rule; items marked `Proposed` below are pending user approval or a PoC (2026-12-07).
- **Decision date:** 2026-12-07
- **Jira:** SCRUM-232 (https://sumak-project.atlassian.net/browse/SCRUM-232); follow-ups listed in `architecture/architecture-overview.md` section 8
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0012 (two layers), ADR-0014 (service granularity), ADR-0015 (parity and promotion), ADR-0009 (DEV local), ADR-0008 (OpenTelemetry), ADR-0010 (saga, outbox, idempotency)
- **Runtime evidence:** none. No account, cluster, network or bridge described here is deployed or tested. Node counts and memory figures are assumptions until measured.

## Context

- Learner Lab limits (`docs/06_AWS/01_Cuentas_red_y_capacidad.md` L72): 9 active EC2 per account across regions, 32 vCPU per region, sizes nano to large, RDS up to medium, `LabRole` only, no IRSA. With `t3.large` (2 vCPU, 8 GiB; `01_Cuentas_red_y_capacidad.md` L27) the binding limit is the 9-EC2 count and RAM, not the 32 vCPU: 9 EC2 give at most 18 vCPU and 72 GiB per account (8 nodes plus a bastion leave about 64 GiB before system overhead).
- The user states that all 10 AWS accounts are for QA and PROD and that DEV is 100 % local (ADR-0009). Earlier drafts that counted `dev` accounts among the 10 were wrong and are discarded.
- The documentation plans QA as one account and PROD as four (`01_Cuentas_red_y_capacidad.md` L62 to L65, L22 to L25). The catalog puts 18 of the 22 services in `prod-core` (`docs/03_Microservicios/01_Catalogo.md`). A single account cannot hold 17 Java processes with replicas plus brokers (`docs/06_AWS/03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L43 states RAM must be budgeted per pod and is critical).
- No private network or cross-account IAM is confirmed (`01_Cuentas_red_y_capacidad.md` L69; `03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L39 forbids assuming Organizations, peering, Transit Gateway, `sts:AssumeRole`, IRSA, VPN or Direct Connect). The documented preferred path is an authenticated application bridge that delivers the outbox by contract, with a local consumer publishing to a local Kafka; a broker or database is never exposed to the Internet. If the PoC fails, multi-account integration must not be declared fulfilled.
- Communication analysis (`docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md` L337 to L361, `01_Comunicacion_y_eventos.md` L28 to L74): `identity`, `config`, `geo`, `media` and `registry` are called synchronously on the request path by incident, works, budget and vote-eligibility. This coupling is addressed by ADR-0016 (Proposed).
- AWS guidance (see ADR-0012): QA mirrors PROD architecture, topology and process; only scale and parameters differ.

## Decision

### 1. Parity rule (Accepted)

QA and PROD have the **same shape**: the same number of accounts, the same domain boundaries, the same communication paths and the same Terraform modules and Helm charts. They differ only in **scale and parameters** (nodes, replicas, memory, instance counts, endpoints, secrets). QA never has the same resources as PROD (PROD has more replicas and capacity).

A layout with two QA accounts against eight PROD accounts was considered and rejected: the cross-account boundaries that exist in PROD would not exist in QA, so QA would test a path that PROD does not use.

### 2. Layout: five accounts per environment (Accepted)

Account naming: `sumak-qa-<domain>` and `sumak-prod-<domain>`, domains `edge`, `identity`, `civic`, `ballot`, `integration`. Mapping of the existing account IDs (`qa` 043043557437, `prod-core` 369879349549) and of the six `PENDING_ASSIGNMENT` entries in `infra/accounts-map.yaml` to these names is pending and belongs to the user. The account `183172833766` (credentials pasted by the user, role unknown) is not used.

| Domain account | Services (19 total) | Platform and infrastructure | PostgreSQL databases | Other stores |
|---|---|---|---|---|
| `edge` | `notification-svc` (1) | `api-gateway`, `bff-mobile`, `bff-admin`, `realtime-gateway` (4 platform components), Redis for gateway and realtime, Keycloak | `sumak_notification` and vendor DB `sumak_keycloak` | |
| `identity` | `identity-svc`, `citizen-profile-svc`, `registry-svc`, `config-svc`, `geo-svc`, `media-svc`, `vote-eligibility-svc` (7) | Local Kafka | 7: `sumak_identity`, `sumak_citizen`, `sumak_registry`, `sumak_config`, `sumak_geo`, `sumak_media`, `sumak_vote_eligibility` | |
| `civic` | `budget-svc`, `works-svc`, `incident-svc`, `search-svc` (4) | Local Kafka, OpenSearch (open source, as a pod) | 4: budget, works, incident (command stores) and `sumak_search` | 3 DynamoDB read-model tables (budget, works, incident), see ADR-0014 |
| `ballot` | `vote-ballot-svc`, `vote-tally-svc` (2) | Local Kafka | 2, on **separate RDS instances**: `sumak_vote_ballot`, `sumak_vote_tally` | |
| `integration` | `report-svc`, `field-ingest-svc`, `agent-svc`, `audit-svc`, `ledger-svc` (5) | RabbitMQ, local Kafka, **its own n8n instance per environment**, 4 Besu validators on dedicated EC2 | 5: report, field-ingest, agent, audit, ledger, and vendor DB `sumak_n8n` | |

Verified counts (against `docs/03_Microservicios/01_Catalogo.md` rows 15 to 36 after merging budget, works and incident per ADR-0014): services 1 + 7 + 4 + 2 + 5 = **19**; PostgreSQL service databases 1 + 7 + 4 + 2 + 5 = **19** (the same 19 as in the catalog: `docs/10_Datos`, 14 core + 1 ballot + 3 integration + 1 ledger); platform components 4 (catalog section "Conteos separados"). Vendor databases (`sumak_keycloak`, `sumak_n8n`) are outside the 19.

Relocations against the documentation: `vote-tally-svc` and `sumak_vote_tally` move out of `rds-core` into `ballot`; `audit-svc` and `ledger-svc` share the `integration` account; `notification-svc` moves with `realtime-gateway` into `edge`; the four platform components and Keycloak are placed explicitly (their account was not documented, `01_Cuentas_red_y_capacidad.md` L63).

### 3. n8n per environment (Accepted)

QA and PROD each have their own n8n instance with its own database, its own Telegram bot and token, its own webhooks and its own secrets, in the `integration` account of each environment. Nothing (data, workflows with secrets, credentials) is copied between environments. This supersedes the "PROD n8n in `sumak-prod-core`, recorded as exception" decision in `architecture/sprint-1-plan.md` L75 and the "one non-prod n8n instance for DEV and QA" in `architecture/sprint-1-tasks.md` L72. DEV n8n runs locally in compose.

### 4. Cross-account communication (Proposed pending the PoC)

- **Synchronous, on the user path:** the BFFs in `edge` call the domain services by gRPC with mTLS (edge E04 in `docs/04_Arquitectura/03_Descripcion_C4_y_aristas_para_diagramas.md`). This is accepted as the only broad synchronous cross-account fan-out.
- **Synchronous, rare:** `vote-eligibility-svc` (identity) calls `vote-ballot-svc` (ballot) to install and seal ballot sets at process preparation and close. It is not on the per-vote path (the urna endpoint is independent and carries no JWT; `docs/04_Arquitectura/02_Concurrencia_y_votacion.md` L32).
- **Asynchronous by outbox bridge:** facts flow by authenticated bridge to the Kafka of the target account. Events that cross accounts are **thin**: identifiers, versions and sanitized fields; no PII, no ballots, no photos, no exact GPS.
- `audit-svc` (integration) receives sanitized facts from all domains; `realtime-gateway` (edge) receives freshness and notification signals from identity, civic and ballot; `ledger-svc` receives from civic, ballot and audit.
- Reference data (configuration rules, territory polygons, eligibility status, published budget program reference) is replicated by events into local read copies instead of synchronous calls (ADR-0016, Proposed).
- Each account has its own local broker (as in `01_Cuentas_red_y_capacidad.md` L64 and L65). The rule AWS-12 (no common broker across environments without an ADR, `docs/06_AWS/04_PoC_y_registro_de_decisiones_bloqueantes.md` L22) is respected: no broker is shared across QA and PROD, and none is shared across domain accounts.

### 5. Step-0 connectivity PoC (Proposed, requires user authorization)

Before any deployment, a one-day PoC between two Learner Lab accounts tests, in order of preference: VPC peering, PrivateLink with a network load balancer, and a public network load balancer with mTLS and an allow-list. Payload is synthetic (AWS-14 in `04_PoC_y_registro_de_decisiones_bloqueantes.md`). Outcome `NOT_RUN` until executed. **Fallback if the PoC fails:** per environment, merge `edge`, `identity` and `civic` into one `core` account (keeping `ballot` and `integration` separate), the same shape in QA and PROD, with the documented capacity ceiling of one account recorded explicitly. The 100,000 target then cannot be supported in Learner Lab at all, which is already the case without measurement.

### 6. Layer 1 functions without an account in Layer 2 (scoped exceptions, Accepted)

| Layer 1 function (ADR-0012) | Layer 2 handling | Reason | What is lost |
|---|---|---|---|
| `management` (Organizations, SCPs) | None | Learner Lab has no Organizations | No central guardrails or consolidated billing |
| `security` and `log-archive` | Each account keeps its logs in its own S3 bucket; CloudTrail to S3 only if the Lab allows it (`03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L13) | No spare account; no cross-account access | Logs are not isolated from the workload they audit |
| `shared-services` | GitHub-hosted runners with temporary credentials; bastion on demand per account | No spare account | The sprint plan decision of an own runner inside the VPC (`architecture/sprint-1-plan.md` L70) is revisited when cluster access needs it |
| `sumak-perf` | Load tests run at reduced scale in the QA accounts | No spare account | No production-equivalent environment; results are never extrapolated (gate 6) |
| `sumak-dr` | Cross-region backups to `us-west-2` and a restore drill inside a PROD account in `us-west-2` using spare EC2 slots (the 9-EC2 quota is global across regions); never a restore of PROD data into QA | No spare account; no data copy between environments | DR remains `NOT_RUN` until drilled; RTO ≤ 1 h stays `TARGET_UNVERIFIED` |

### 7. High availability and disaster recovery (Proposed)

HA and DR are separated to resolve the contradiction between RTO-HA-01 ("three availability zones", warm standby) and `docs/06_AWS/01_Cuentas_red_y_capacidad.md` L75 and `docs/08_Seguridad/02_Continuidad_y_backups.md` L26 ("do not assume a hot replica"): HA is in-region (workloads spread across three availability zones with replicas, RDS Multi-AZ if the Lab allows it); DR is cross-region by restoring backups with fencing, no active-active and no assumed hot replica.

### 8. Initial node plan (assumption, to be replaced by measurement)

Instance type `t3.large` (2 vCPU, 8 GiB). The numbers below are starting points, not evidence. The RAM per pod is not documented anywhere and must be measured first (see "Measurement first").

| Account | PROD nodes (cap) | QA nodes | Notes |
|---|---|---|---|
| `edge` | 3 (6) | 2 | Scales with websocket connections; bastion is one extra EC2 on demand |
| `identity` | 3 (6) | 2 | |
| `civic` | 3 or 4 (6) | 2 | OpenSearch is memory heavy |
| `ballot` | 3 (6) | 2 | Small; three nodes for three availability zones |
| `integration` | 3 EKS + 4 Besu = 7, plus bastion = 8 (9) | 2 EKS + 1 or 2 Besu | Besu validators are dedicated EC2 as documented |

QA runs one replica per service; PROD runs two or more per critical service. HPA and cluster autoscaling are enabled only after capacity is measured (`docs/04_Arquitectura/01_Vistas_y_patrones.md` L74; `01_Cuentas_red_y_capacidad.md` L76).

### 9. OpenTelemetry Collector per account (Proposed)

One Collector per node as a DaemonSet (ADR-0008) in every account, exporting to the Grafana-stack backends (ADR-0008 amendment 2026-12-17, which replaces CloudWatch/X-Ray; hosting per account is open). A central Collector or Grafana in a shared account is not possible without a cross-account path. This replaces the documentation entry "telemetry 2 large in `shared-services`" (`01_Cuentas_red_y_capacidad.md` L17) and settles its contradiction with `03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L134.

### 10. Measurement first (Accepted)

Before fixing replicas, heap sizes or pool sizes, the local compose stack (`infra/local`) is used for a first benchmark with `docker stats` and k6 to obtain real resident memory and throughput per service. This is the first measured input to the RAM budget demanded by `docs/06_AWS/03_Mapa_de_recursos_y_dependencias_por_cuenta.md` L43. It is not valid evidence for AWS capacity (gate 6).

## Decision status per item

| Item | Status |
|---|---|
| 1 Parity rule; 2 five-plus-five layout; 3 n8n per environment; 6 exceptions; 10 measure first | Decided by the user |
| 4 Cross-account communication; 5 PoC; 7 HA/DR; 8 node plan; 9 Collector per account | Proposed: pending the PoC, user approval and measurement |
| Mapping of real account IDs to names | Pending (user) |

## Options considered

| Option | Verdict |
|---|---|
| A. Documented plan: QA one account, PROD four (`prod-core` with 18 services) | Rejected: one account cannot hold the workload and QA does not mirror PROD |
| B. Two QA accounts and eight PROD accounts | Rejected: boundaries untested in QA |
| C. Five plus five, same shape (**selected**) | Selected |
| D. Four plus four plus a DR account (merge `edge` and `identity`) | Rejected for now: edge scaling by websocket connections and identity would share nodes; revisit if the PoC or measurement demands it |
| E. One account per environment (professional target) | Layer 1 (ADR-0012), not deployable in Learner Lab |

## Challenge and trade-offs

- **Operations:** ten EKS clusters, ten Terraform roots and several local brokers for one developer. Mitigation: the same modules for all accounts, parameterized (ADR-0015).
- **Latency and availability:** the edge-to-domain hop crosses accounts on the user path. It must be measured; if it fails the PoC, the fallback applies.
- **QA parity is shape, not capacity:** QA cannot evidence load or disaster recovery; both remain `NOT_RUN`.
- **Isolation:** `audit-svc` and `ledger-svc` share an account with integration; `ballot` is isolated because `LabRole` is the only role and an account is the only strong boundary between eligibility, ballot and tally.
- **Documentation conflict:** `docs/06_AWS/01` ("tope plan original": QA 7, PROD four accounts, `staging-perf` 9, `shared-services` 6, `governance` 0) is superseded; the update is logged in `architecture/architecture-overview.md`.
- **Cost of the choice:** more accounts also mean more credit pools (to verify), but also more places to pay for idle clusters.

## Consequences

- Terraform roots and account IDs in `infra/accounts-map.yaml` must follow the new names (follow-up tickets; no apply without user approval).
- The quality gates and promotion workflows must target five accounts per environment (ADR-0015).
- `docs/03_Microservicios`, `docs/06_AWS`, `docs/10_Datos` and `docs/04_Arquitectura` are updated; Confluence mirrors them.
- Learner Lab quota statements are unchanged; nothing here claims capacity, availability or compliance.

## Evidence and validation

- Source facts: `docs/06_AWS/01`, `03`, `04`; `docs/03_Microservicios/01_Catalogo.md`; `docs/11_Contratos/01` and `02`; `docs/10_Datos/05_Persistencia_fisica_por_region_cuenta_y_AZ.md`; `infra/accounts-map.yaml`.
- Validation: connectivity PoC `NOT_RUN`; node plan unmeasured; DR drill `NOT_RUN`.
