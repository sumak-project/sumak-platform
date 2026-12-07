# ADR-0014: Budget, works and incident run command and query in one service each (22 services become 19)

- **Record status:** `Accepted` (2026-12-07, decided by the user). Items marked `Proposed` are pending approval or measurement.
- **Decision date:** 2026-12-07
- **Jira:** SCRUM-232 (https://sumak-project.atlassian.net/browse/SCRUM-232); follow-ups listed in `architecture/architecture-overview.md` section 8
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0010 (saga, outbox, idempotency), ADR-0013 (account topology), ADR-0016 (reference-data replication), ADR-0017 (runtime standards), supersedes the open CQRS note `remind-cqrs-single-service-decision`
- **Runtime evidence:** none. These services are outside Sprint 1 (Sprint 1 is `identity-svc`, `config-svc` and n8n). Nothing is implemented, deployed or measured.

## Context

- The documentation separates each of BUDG, WORKS and INC into a command service (PostgreSQL, PostGIS for works and incident) and a query service (DynamoDB): `docs/03_Microservicios/01_Catalogo.md` L19 to L27 (`budget-command-svc`, `budget-query-svc`, `works-command-svc`, `works-query-svc`, `incident-command-svc`, `incident-query-svc`); `docs/04_Arquitectura/01_Vistas_y_patrones.md` L40; `docs/05_Tecnologias/01_Inventario_y_decisiones.md` L44 and L123.
- What the requirement actually mandates: RTO-DATA-01 (`docs/01_Producto/Requisitos_Trazados/RTO_DATA.md` L9, `INCLUIDO / VALIDAR`): "write stores and read models must be separated according to CQRS and must not compete with critical write transactions". It mandates separate **stores and models**; it does not name separate deployable services. The service split is the catalog's design choice (`01_Catalogo.md` L11).
- QA-13 (`docs/13_Pruebas/01_Plan_de_pruebas_y_calidad.md` L37): the CQRS reader shows freshness and never reads the command PostgreSQL.
- The Postgres materialized-view alternative is mentioned once (`docs/05_Tecnologias/02_Fichas_de_decision_por_tecnologia.md` L22) with no documented trade-offs.
- Data and traffic profile per domain (research of 2026-12-07 in `docs/10_Datos/budget-*`, `works-*`, `incident-*`, `03_DynamoDB_CQRS_accesos_y_indices.md`; all volumes and rates are `NOT DOCUMENTED`):
  - **Budget:** 19 command entities; invariant-critical `budget_line` with `paid <= accrued <= committed <= codified`. Writes are rare and bursty (publication, reforms, quarterly cycle: publication by day 15 after quarter, RF-BUDG-19). Citizens read only published macro values (RF-BUDG-14), which are immutable per published version.
  - **Works:** 15 command entities including a PostGIS point and an immutable status history. Reads are mostly public (card, map, comparator). DynamoDB has no geo index: "nearby works" and map views are not solvable from the read model; the documentation does not say whether `geo-svc` or `search-svc` solves them.
  - **Incident:** `incident` with PostGIS point (restricted personal data), assignment, up to 5 photos of 5 MB (bytes in S3). Only domain with unpredictable bursts (mass reporting in emergencies). The operator queue filters by category, parish, status, type and age (RF-INC-11), which needs more DynamoDB indexes than the designed `SCOPE#parish` key; the documentation flags hot-partition risk without resolving it.
- Limits: RDS up to medium and 100 GB (`01_Cuentas_red_y_capacidad.md` L72); 19 services plus 4 platform components are 23 Java processes (catalog "Conteos separados"). Memory per pod is not measured.

## Decision

1. **One deployable service per domain:** `budget-svc`, `works-svc`, `incident-svc`. Services in the catalog go from 22 to **19**. The six `*-command-svc` and `*-query-svc` names are retired; the catalog is updated.
2. **The stores stay separated** to honor RTO-DATA-01 and QA-13: PostgreSQL write stores and DynamoDB read models (`sumak_budget_read`, `sumak_works_read`, `sumak_incident_read`, 3 tables). The read-model stores, event contracts and gRPC read API names are unchanged, so consumers do not change.
3. **Inside each service, command and query are separate modules** with enforced rules (all Accepted):
   - The `query` module never imports the `command` module, JPA entities or PostgreSQL repositories (ArchUnit rule that fails CI).
   - Separate connection pools and thread pools (bulkheads) for command, query, outbox relay and projection consumers.
   - Two Spring profiles, `command` and `query`, in **one image and one chart**. Initially one Deployment activates both profiles; a split is a Helm values change that creates two Deployments from the same image.
   - The `query` side holds no PostgreSQL credentials in its own deployment once split.
4. **Split triggers (Accepted, measurable).** Split a domain into two Deployments when any of these is observed: (a) load tests show read traffic degrading command latency or error rate; (b) read replicas must scale independently; (c) memory profiles of command and query differ enough that the combined pod no longer fits the budget; (d) measured projection lag breaks the freshness target. **`incident` is split first** if problems appear.
5. **Consistency contract (Proposed values):**
   - The author of a change sees it immediately: commands return `commandId`, `aggregateId` and `sourceVersion`, and the author reads by that version (`03_DynamoDB_CQRS_accesos_y_indices.md` L29).
   - Other readers are eventually consistent. Target (assumption, not documented, `SLO_PROJECTION_FRESHNESS` has no value in `docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md` L34): projection lag p95 at most 5 s in normal operation; after an outage, catch-up measured in minutes. To be confirmed by the user and by measurement.
   - Every projected item carries `projectionUpdatedAt`; on lag the UI shows "data updating" and never reads the command table.
6. **Synchronization and recovery (Accepted mechanics, Proposed numbers):**
   - Change leaves the command transaction through the transactional outbox (ADR-0010), is published to Kafka, and the projection consumer is idempotent on `event_id` plus source version, writes the DynamoDB item in one transaction with its inbox record, and commits the offset only after the write (the pattern of SCRUM-219).
   - **Query side down:** Kafka retains the events; the consumer resumes from its last committed offset. Requirement: topic retention longer than the worst tolerated outage (proposal: 7 days, assumption).
   - **Command side down:** the query side keeps serving the last projection with its freshness stamp; no read goes to the command store.
   - **Kafka down:** the outbox accumulates in PostgreSQL and the relay catches up on recovery; outbox table growth is monitored.
   - **Corrupt or missing projection:** rebuild from Kafka replay or an authorized snapshot with watermark into a new generation, validate, then cut over (`docs/10_Datos/budget-query-svc.md` L146 to L157, `works-query-svc.md` L136 to L147, `incident-query-svc.md` L116 to L118).
   - Catch-up time is the accumulated backlog divided by net processing rate (rate minus arrival rate). Example with invented numbers for method only: 50 events/s arrival, 200 events/s processing, 10 min outage: backlog 30,000 events, catch-up about 200 s. Real figures come from measurement.
7. **Domain-specific notes:**
   - **Budget:** published versions are immutable; the public read path is served from a projection cached by version number. Cross-program aggregation and the COOTAD percentage rules stay computed on the command side and projected as `ASSESSMENT` items (`budget-query-svc.md` L153).
   - **Works:** the public card and list come from DynamoDB (GSIs by parish and status, and by program). Spatial queries (nearby, bounding box) need a decision between `geo-svc` (PostGIS) and `search-svc` (open decision A).
   - **Incident:** "my incidents" and detail come from DynamoDB. The operator queue store is an open decision (B): PostgreSQL with indexes or OpenSearch. The geofence check and duplicate detection stay on the PostGIS side (RF-INC-04, RF-INC-17).

## Decision status per item

| Item | Status |
|---|---|
| 1 One service per domain, 22 to 19 | Decided by the user |
| 2 Stores stay separated | Accepted (follows RTO-DATA-01) |
| 3 Module and profile rules | Accepted by the architect as the condition that makes a later split cheap |
| 4 Split triggers; incident first | Decided by the user (incident first); the four triggers are the architect's proposal |
| 5 and 6 numbers (5 s, 7 days) | Proposed assumptions |
| Open decisions A (works map) and B (incident operator queue) | Open |

## Options considered

| Option | Verdict |
|---|---|
| A. Six services as documented | Rejected for now: six JVMs against a memory budget not yet measured; the benefit is not yet demonstrated |
| B. One service per domain with enforced modules (**selected**) | Selected: reversible, fewer pods, one pipeline per domain |
| C. One service and one store (PostgreSQL with read replica or materialized view) | Rejected for incident and works (read scaling is capped by RDS up to medium and spatial and multi-filter reads suit PostgreSQL only for incident); acceptable fallback if DynamoDB proves a poor fit; needs the user to decide whether a read replica satisfies RTO-DATA-01 |

## Challenge and trade-offs

- The documented split is a conservative design with the benefits of independent scaling and failure isolation. Merging gives up that isolation until a split: one JVM, one garbage collector and shared pods. Mitigation is the bulkheads and the measurable triggers above.
- Splitting later is cheap only if the module rules are enforced from day one; with a single developer the shortcut of reading the command table from the query code is the main risk. The ArchUnit rule is therefore mandatory, not optional.
- "Always synchronized" is not achievable with two stores: there is an inevitable lag. What can be guaranteed is read-your-writes for the author, a bounded and measured lag for others, and visible freshness. A domain that truly requires every reader to see every write immediately would need a single store; none of the three requires it according to the documentation.
- The load evidence (reads 90 to 99 percent, 6,000 reads/s) is hypothetical (`docs/04_Arquitectura/05_Modelo_de_capacidad_100000_usuarios_y_carga.md` L15); the decision does not rely on it.

## Consequences

- `docs/03_Microservicios/01_Catalogo.md` and the service sheets, `docs/10_Datos/*-command-svc.md` and `*-query-svc.md`, `docs/04_Arquitectura/01` L40, `docs/05_Tecnologias/01` and `02`, and `docs/11_Contratos` naming are updated to the three service names, keeping the store split. The contract event names are unchanged; the open conflict `ParameterChanged` versus `ConfigurationRulePublished` is not resolved here.
- The catalog statement "22 services" becomes 19 services plus 4 platform components; the count of 22 Java entries in other documents is revised.
- Follow-up tickets: ArchUnit rule, profile-aware chart, projection pipeline, decisions A and B. None are in Sprint 1.

## Evidence and validation

- Sources: see Context. Tests for the module rules and the recovery mechanics are `NOT_RUN` (nothing implemented). The recovery numbers are method examples, not measurements.
