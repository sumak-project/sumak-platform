# ADR-0008: OpenTelemetry as the Single Instrumentation Standard behind a Decoupled Collector

- **Record status:** `Accepted` (decision); implementation `pendiente`
- **Decision approval:** project owner direction, 2026-12-06
- **Decision date:** 2026-12-06
- **Jira:** SCRUM-190 (this ADR); implementation SCRUM-191..198
- **Decision owner:** SUMAK platform architecture
- **Runtime evidence:** none. Nothing is deployed in AWS in this phase; every runtime statement below is `propuesto`, `pendiente` or `NOT_RUN`.
- **Amended:** 2026-12-17 (SCRUM-345): the Grafana stack replaces CloudWatch/X-Ray as backend. See "Amendment 2026-12-17"; where it conflicts with older sections below, the amendment prevails.
- **Supersedes in part:** the telemetry sentence of `docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md` ("Micrometer/OpenTelemetry + Prometheus/Grafana/CloudWatch si permisos"), which left the instrumentation and backend open.

## Context

- The Logging standard (SCRUM-184, `AGENTS.md`) fixes JSON logs, `correlation_id`, `trace_id` and `span_id`, but not where those ids come from, and there is no standard for traces or metrics.
- `identity-svc` already depends on `micrometer-tracing-bridge-otel`; other services have nothing.
- The Learner Lab restricts IAM (see "Learner Lab assessment"). Backends must be chosen without assuming new roles, IRSA or managed Grafana.
- Backends will probably change (CloudWatch and X-Ray now, Grafana/Loki/Tempo/Prometheus later). Services must not have to change when they do.
- The ballot box (urna) must not correlate `trace_id` (RTO-OBS-01, `AGENTS.md`).

## Decision

1. **OpenTelemetry is the single instrumentation standard** for every service, adapter, handler, job, function and script: traces, metrics, and the ids used for log correlation. `trace_id` and `span_id` in logs come from the active OpenTelemetry span context; `correlation_id` remains the SUMAK business correlation id (MDC) and is also set as a span attribute.
2. **Services speak only OTLP** (gRPC or HTTP) to an **OpenTelemetry Collector**, using the AWS Distro for OpenTelemetry (ADOT) build. Services never call X-Ray, CloudWatch, Loki, Tempo, Prometheus or vendor SDKs directly. An ArchUnit rule enforcing this is planned in SCRUM-191 (`pendiente`).
3. **Initial backends: CloudWatch** (logs; metrics through EMF) **and AWS X-Ray** (traces). They are configured **only in the Collector** (exporters, credentials, region). No service holds backend configuration.
4. **The Collector is the decoupling point.** Grafana, Loki, Tempo or Prometheus can be added or can replace backends by Collector configuration only (OTLP, OTLP/HTTP, Prometheus remote write, Loki exporters). No service code or image changes.
5. **Urna exclusion** (below) and **sensitive attribute rules** (below) are mandatory.
6. Nothing is deployed to AWS until the user approves it explicitly.

## Options considered

| Option | Cost | Ops burden | Learner Lab fit | Query power | Lock-in |
|---|---|---|---|---|---|
| A. CloudWatch + X-Ray via ADOT Collector (**selected first**) | Pay per ingest/storage; small at MVP volume (not measured) | Low: managed backends, only the Collector to run | Best candidate, but permissions `pendiente` | Basic (Logs Insights, X-Ray service map); weak for cross-signal exploration | Low, because services use OTLP; backend choice sits in the Collector |
| B. Loki + Tempo + Prometheus + Grafana self-hosted in EKS | No service fee, but node CPU/RAM and S3 or disk | High: 4+ stateful components to size, upgrade, back up and secure | Constrained by 9 EC2 and 32 vCPU per account; S3 access from pods without IRSA `pendiente`; Grafana/Prometheus already listed as "si cabe" in `docs/06_AWS` | Best (LogQL, TraceQL, PromQL, exemplars) | None |
| C. Grafana Cloud or another managed SaaS | Free tier then per usage; external data transfer | Low | Needs egress and a token secret; data leaves AWS, so a data-transfer review is required (`docs/09_DevOps` already asks this for Sentry) | Best | Medium (account, quotas), mitigated by OTLP |
| D. Vendor/backend SDKs called directly from services | Same as backend | Spread across every service | Needs credentials in every pod | Backend specific | **High**; every backend change is a code change in 22 services |

Option D is rejected. Option B is the target migration (see below) once capacity is measured. Option C is not adopted without a data-transfer review.

## Learner Lab assessment

Verified in `docs/06_AWS/` (documentation only, not runtime):

- No custom IAM, no IRSA, no AssumeRole assumed; EKS uses `LabEksClusterRole`/nodegroup; pods have no per-workload role (`02_Servicios_y_PoC.md`, `03_...`).
- CloudWatch is a candidate for application metrics, logs and alarms "si permitido"; CloudTrail cannot write to CloudWatch Logs in the Lab; "Prometheus/OTel complementa" (`02_Servicios_y_PoC.md`).
- Capacity is capped at 9 running EC2 and 32 vCPU per region per account. Grafana/Prometheus are listed in shared-services only "si cabe".

`pendiente` / `NOT_RUN` (not documented, not tested, not invented here):

- Whether LabRole (or the node instance role) may call `xray:PutTraceSegments`, `xray:PutTelemetryRecords` and CloudWatch `PutMetricData`/`logs:PutLogEvents` from pods, and whether any limit on X-Ray or CloudWatch ingestion applies.
- Whether X-Ray is available in the Lab accounts at all (the docs do not mention it).
- How the Collector obtains credentials without IRSA (node instance profile is the only proposed path).
- CloudWatch retention, ingestion quotas and cost in the Lab.
- Availability of Amazon Managed Grafana/Prometheus (not assumed).
- S3 access from pods for Loki/Tempo storage, and EKS node headroom for option B.
- ADOT image pull (public ECR) versus an image copied to the account ECR.

Each item is a PoC task for SCRUM-193/194 and must be recorded before any "PASS".

## Collector topology (propuesto)

- **Agent**: one Collector per node (DaemonSet) receiving OTLP on `localhost`/node address from pods; adds `k8s` metadata, applies the memory limiter and batch processors, and forwards.
- **Gateway**: one small Deployment (1 replica per environment at first) holding backend exporters, tail sampling and the urna drop rule. Only the gateway holds backend credentials/configuration.
- Alternative if node headroom is tight: a single gateway Deployment and no DaemonSet. A per-pod sidecar is not proposed (resource cost with 22 services). The choice is confirmed in SCRUM-193.
- Pipelines: `traces` to X-Ray; `metrics` to CloudWatch via EMF; `logs` stdout JSON collected by the agent (filelog) to CloudWatch Logs. Log format remains the `sumak-logging` JSON.
- Service configuration is limited to standard OTel environment variables (`OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_SERVICE_NAME`, `OTEL_RESOURCE_ATTRIBUTES`, `OTEL_TRACES_SAMPLER`, `OTEL_TRACES_SAMPLER_ARG`).

## Resource attributes

Every signal carries `service.name`, `service.version` (same value as the log `version`), `deployment.environment` (`dev`, `qa`, `prod`, same value as the log `environment`) and, from the agent, Kubernetes namespace/pod. Log field names stay snake_case as in the Logging standard.

## Sampling policy

- **Decision (user, 2026-12-06): 100% sampling in DEV, QA and PROD for now**, because volume is low. Head sampling stays parent-based (`parentbased_traceidratio`) and the ratio is configurable per environment through `OTEL_TRACES_SAMPLER_ARG` (default `1.0` everywhere, implemented by `libs/sumak-observability`, SCRUM-191). Invalid values log `WARN` and fall back to `1.0`.
- This supersedes the earlier proposal of `0.1` for QA and PROD. Because every trace is kept at the head, errors and slow traces are not lost to head sampling.
- **Revisit with real traffic (SCRUM-194, `pendiente`):** when volume and CloudWatch/X-Ray cost are measured, decide between lowering the head ratio and Collector **tail sampling** at the gateway (policies: status error, latency above a threshold, plus a probabilistic baseline). Trade-off: a low head ratio discards traces before the Collector can keep errors, so tail sampling needs a head ratio of `1.0`, at the price of more Collector load.
- Metrics are not sampled.

## Urna (ballot box) exclusion

- The urna service must **not emit or correlate `trace_id` or `span_id`**. OpenTelemetry is a **no-op** there: no SDK exporter, no auto-instrumentation, no OTLP endpoint configured, and **no W3C `traceparent`/`tracestate` propagation in or out** (inbound headers ignored, outbound never added).
- Correlation in urna uses only `correlation_id`, per the existing rule. The log encoder keeps `<urna>true</urna>`, which omits `trace_id`/`span_id`.
- Enforcement: a test in SCRUM-191/192 asserts the no-op tracer, the absence of an exporter and of propagation headers (`pendiente`).
- Defense in depth: the Collector gateway drops any span or log record whose `service.name` is the urna service and strips `trace_id`/`span_id` from its logs, so a misconfiguration cannot leak correlation to a backend (`propuesto`, `NOT_RUN`).
- Callers of urna (BFF, gateway) must not propagate trace context to it; the outbound call is made without `traceparent`.

## Sensitive data in telemetry

Reuse the `LogSanitizer` rules for span attributes, span events, exception messages and metric labels: never JWT or bearer tokens, cédula/RUC, credentials, keys, ballots/votes, photos/EXIF, presigned URLs (including query signatures) or exact GPS. Exceptions are recorded by class name only. Metric labels must be low cardinality (no user, cédula or ids). The sanitizer is shared with the OTel instrumentation, and the Collector gateway applies an `attributes`/`redaction` processor as a second line (`propuesto`). Technical telemetry never replaces business audit records.

## Migration path to Grafana/Loki/Tempo (no service code changes)

1. **Prepare**: size capacity (EKS headroom, S3 access for storage) and record the Lab permissions that were `pendiente`. Deploy Loki, Tempo, Prometheus and Grafana in a non-PROD environment.
2. **Dual export**: add the new exporters to the gateway Collector configuration next to X-Ray and CloudWatch. Roll out only the Collector config.
3. **Parity check**: compare, for a fixed period, trace counts and error traces, log volume, metric series and a set of reference queries and alerts against CloudWatch/X-Ray. Record the result as evidence; failures block the next step.
4. **Cutover**: point dashboards and alerts to Grafana; keep dual export for an agreed period.
5. **Remove** the CloudWatch/X-Ray exporters from the Collector configuration if desired (the dropped backends stay available to rollback until then).
6. **Rollback** at any step: revert the Collector configuration to the previous exporters. Services, images and OTLP endpoints are unchanged, so rollback needs no service redeploy.

Promotion follows the same reviewed commit and per-environment approval rules as any other change (`AGENTS.md`).

## Consequences

- One instrumentation API in all services; backend change is a configuration change.
- The Collector becomes a critical dependency for telemetry only: services must not fail or block when the Collector is down (bounded queues, drop on overflow, `WARN` log). Telemetry loss is acceptable; business availability is not traded for it.
- Extra CPU/RAM per node or pod for the Collector and the OTel SDK/agent (not measured).
- ADOT and OTel Java versions need pinning and compatibility review (Micrometer bridge versus the OTel SDK); this belongs to SCRUM-191.
- Cost of CloudWatch/X-Ray ingestion is unmeasured; sampling and log level limit it.

## Risks

| Risk | Mitigation |
|---|---|
| Lab permissions block X-Ray/CloudWatch from pods | PoC first (SCRUM-193/194); fallback is Option B or Collector `debug`/file exporter for evidence only |
| Urna correlation leak through a misconfigured service | No-op test, no endpoint configured, Collector drop rule |
| Sensitive values in span attributes | Shared sanitizer, redaction processor, security tests |
| Collector outage or overload | Memory limiter, bounded queues, non-blocking exporters |
| Sampling hides errors | Tail sampling proposal, decided with measurements |
| Cardinality and cost growth | Label rules, ratio per environment, budget review with `docs/09_DevOps` cost register |

## Rollback of this decision

The change is documentation and standard only until implementation. If the Collector approach proves unworkable in the Lab, services keep logging with `correlation_id` only and no tracing; a superseding ADR records the alternative. No data or secret is copied between environments by this decision.

## Evidence language

Everything about runtime behavior, permissions, cost, sampling results, Collector deployment and parity is `propuesto`, `pendiente` or `NOT_RUN`. Nothing is deployed. This ADR is not evidence that any gate passes.

## References

- Jira: SCRUM-190 (ADR and rules), SCRUM-191 (shared library and ArchUnit), SCRUM-192 (service adoption), SCRUM-193 (Collector), SCRUM-194 (backends and sampling), SCRUM-195..198 (follow-up adoption and validation).
- Confluence: "MVP v2.1 · 09_DevOps · Observabilidad por microservicio, riesgos y medición de costos" (page 10191056) and child page "ADR-0008 · OpenTelemetry observability standard".
- `AGENTS.md` "Logging standard" and "Observability standard"; `libs/sumak-logging/README.md`; `docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md`; `docs/01_Producto/Requisitos_Trazados/RTO_OBS.md`; `docs/06_AWS/02_Servicios_y_PoC.md`.

## Amendment 2026-12-17: Grafana stack replaces CloudWatch/X-Ray

- **Status:** `Accepted` (user decision, 2026-12-17; Jira SCRUM-345). Implementation in QA/PROD `pendiente`; nothing is deployed.

### Context

- The original decision selected Option A (CloudWatch + X-Ray) first and Grafana later. The user decided to drop CloudWatch/X-Ray as the observability backend and use the same Grafana stack in every environment.
- `infra/local` already runs the OTel Collector with Loki, Tempo, Prometheus and Grafana (traces to Tempo, logs to Loki, metrics scraped by Prometheus, provisioned datasources). This exists in DEV compose only; no QA/PROD Collector or Grafana is deployed (SCRUM-193/311 are not evidence).

### Decision

1. The backend is Loki (logs), Tempo (traces), Prometheus (metrics) and Grafana (UI/alerts), fed by the Collector. This supersedes decision item 3 (CloudWatch/X-Ray first) and the "selected first" mark of Option A; the Migration path below is no longer a future step but the target, without the CloudWatch/X-Ray dual-export phase.
2. Unchanged: services speak only OTLP to the Collector; backends are configured only in the Collector; urna no-op; sensitive-data and sampling rules; no service code change.
3. AWS managed services (ALB, RDS) still emit their own CloudWatch metrics; Grafana may read them as a datasource. Services do not call CloudWatch.

### Consequences

- Same tooling and queries (LogQL, TraceQL, PromQL) from local to QA/PROD, which supports environment parity.
- The team operates 4+ stateful components (or buys a managed offer) instead of using managed CloudWatch/X-Ray; capacity, storage, retention and upgrades become our responsibility.
- Tickets worded "CloudWatch first" (for example SCRUM-194) need to be reworded when selected.

### Trade-offs and Learner Lab limits

- Hosting cost and node headroom: 9 running EC2 and 32 vCPU per account per region; Loki/Tempo/Prometheus/Grafana compete with services. Not measured.
- Persistent storage: S3 access from pods without IRSA and EBS availability are `pendiente`.
- Managed Grafana/Prometheus availability in the Lab is not assumed; Grafana Cloud needs egress and a data-transfer review (Option C).
- Ingestion cost is replaced by compute and storage cost; both unmeasured.

### Still open (not decided here)

- Where Grafana and its backends run in QA and PROD (self-hosted in EKS, one per account or shared, managed or SaaS). Option B or C is chosen in the owning ticket with a capacity measurement and, if needed, a new ADR.
- Retention, alert routing and dashboards-as-code format.
- ADR-0013 section 9 hosting per account.
