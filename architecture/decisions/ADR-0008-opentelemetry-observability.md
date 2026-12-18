# ADR-0008: OpenTelemetry as the Single Instrumentation Standard behind a Decoupled Collector

- **Record status:** `Accepted` (decision); QA exception approved 2026-12-13 (SCRUM-311)
- **Decision approval:** project owner direction, 2026-12-06
- **Decision date:** 2026-12-06
- **Jira:** SCRUM-190 (this ADR); implementation SCRUM-191..198
- **Decision owner:** SUMAK platform architecture
- **Runtime evidence:** see SCRUM-311 for QA; the original assessment below predates that deployment.
- **Supersedes in part:** the telemetry sentence of `docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md` ("Micrometer/OpenTelemetry + Prometheus/Grafana/CloudWatch si permisos"), which left the instrumentation and backend open.

## Context

- The Logging standard (SCRUM-184, `AGENTS.md`) fixes JSON logs, `correlation_id`, `trace_id` and `span_id`, but not where those ids come from, and there is no standard for traces or metrics.
- `identity-svc` already depends on `micrometer-tracing-bridge-otel`; other services have nothing.
- The Learner Lab restricts IAM (see "Learner Lab assessment"). Backends must be chosen without assuming new roles, IRSA or managed Grafana.
- Backends will probably change (CloudWatch and X-Ray now, Grafana/Loki/Tempo/Prometheus later). Services must not have to change when they do.
- The ballot box (urna) must not correlate `trace_id` (RTO-OBS-01, `AGENTS.md`).

## Decision

1. **OpenTelemetry is the single instrumentation standard** for every service, adapter, handler, job, function and script: traces, metrics, and the ids used for log correlation. `trace_id` and `span_id` in logs come from the active OpenTelemetry span context; `correlation_id` remains the SUMAK business correlation id (MDC) and is also set as a span attribute.
2. **Services speak only OTLP** (gRPC or HTTP) to an **OpenTelemetry Collector**, using ADOT by default with the QA exception below. Services never call X-Ray, CloudWatch, Loki, Tempo, Prometheus or vendor SDKs directly.
3. **Initial backends: CloudWatch** (logs; metrics through EMF) **and AWS X-Ray** (traces). They are configured **only in the Collector** (exporters, credentials, region). No service holds backend configuration.
4. **The Collector is the decoupling point.** Grafana, Loki, Tempo or Prometheus can be added or can replace backends by Collector configuration only (OTLP, OTLP/HTTP, Prometheus remote write, Loki exporters). No service code or image changes.
5. **Urna exclusion** (below) and **sensitive attribute rules** (below) are mandatory.
6. Nothing is deployed to AWS until the user approves it explicitly.

## QA exception (SCRUM-311, 2026-12-13)

ADOT v0.51.0 failed Trivy with four HIGH findings. QA uses the upstream
`otel/opentelemetry-collector-contrib:0.167.0` linux/amd64 digest pinned in
`scripts/sumak/images.py`, scanned before mirroring to immutable QA ECR.
This keeps `awsxray`, `awsemf` and `awscloudwatchlogs` without a custom build,
but gives up AWS distribution testing and ships unused components. Revalidate
configuration and vulnerabilities on each upgrade. If no upstream digest clears
the gate, build only the required components with ocb and patched Go.

Use one private gateway to conserve node resources. Only the six named QA
applications are accepted; no host log mounts, Grafana, or static credentials.
OTLP logs require an application exporter; stdout alone is not ingested.
Seven-day retention covers both CloudWatch log groups. Extracted metrics follow
CloudWatch retention; [X-Ray retains traces for 30 days, not adjustable](https://docs.aws.amazon.com/general/latest/gr/xray.html).
The QA smoke reached OTLP but the node role denied log and trace writes.
Application rollout is blocked pending a permitted workload identity.
See the [runbook](../../scripts/qa/README.md).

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

Only the checks recorded in SCRUM-311 establish QA runtime evidence. Cost, sampling outcomes and parity remain unverified. This ADR is not evidence that any gate passes.

## References

- Jira: SCRUM-190 (ADR and rules), SCRUM-191 (shared library and ArchUnit), SCRUM-192 (service adoption), SCRUM-193 (Collector), SCRUM-194 (backends and sampling), SCRUM-195..198 (follow-up adoption and validation).
- Confluence: "MVP v2.1 · 09_DevOps · Observabilidad por microservicio, riesgos y medición de costos" (page 10191056) and child page "ADR-0008 · OpenTelemetry observability standard".
- `AGENTS.md` "Logging standard" and "Observability standard"; `libs/sumak-logging/README.md`; `docs/09_DevOps/04_Observabilidad_SLO_alertas_y_costos.md`; `docs/01_Producto/Requisitos_Trazados/RTO_OBS.md`; `docs/06_AWS/02_Servicios_y_PoC.md`.
