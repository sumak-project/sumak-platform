# sumak-observability

Shared OpenTelemetry standard (SCRUM-191, ADR-0008). Services speak only OTLP to an OpenTelemetry Collector; backends (the Grafana stack: Loki, Tempo, Prometheus; ADR-0008 amendment 2026-12-17) are Collector configuration. No vendor SDK is allowed here or in services. This library covers traces and log correlation; metrics and service adoption are separate tickets (SCRUM-192 and later).

## Configuration (environment)

| Variable | Default | Meaning |
|---|---|---|
| `OTEL_SERVICE_NAME` | caller-provided | `service.name` |
| `APP_VERSION` | `unknown` | `service.version` (same source as the log `version`) |
| `SUMAK_ENV`, else `SUMAK_ENVIRONMENT` | `dev` | `deployment.environment` (same as the log `environment`) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | none | Collector `http(s)` URL, no credentials. Absent or invalid: no exporter (spans still exist for log correlation) |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc` | `grpc` or `http/protobuf` (`/v1/traces` is appended) |
| `OTEL_TRACES_SAMPLER_ARG` | `1.0` | Parent-based ratio in `[0,1]`. 100% in DEV, QA and PROD for now (user decision 2026-12-06, revisited in SCRUM-194). Invalid values log `WARN` and use `1.0` |
| `SUMAK_OBSERVABILITY_MODE` | `standard` | `urna` enables the no-op. An unknown value fails closed to `urna` |

Resource attributes values must match `[A-Za-z0-9._-]{1,64}`, otherwise the default is used with a `WARN`.

## Adopt in a service

```kotlin
dependencies {
    implementation(project(":libs:sumak-observability"))
    testImplementation(testFixtures(project(":libs:sumak-observability")))
}
```

```java
SumakObservability obs = SumakObservability.create(ObservabilityConfig.fromSystemEnv("identity-svc"));
Span span = obs.tracer().spanBuilder("link_user").startSpan();
try (var scope = obs.mdcScope(span)) { // sets MDC trace_id / span_id for sumak-logging
  // ... business code, logs now carry trace_id and span_id
} finally {
  span.end();
}
// on shutdown: obs.close() (jobs/functions call obs.flush() before exit)
```

`correlation_id` (MDC, `sumak-logging`) is copied to every span as the `correlation_id` attribute. Architecture guard in a service:

```java
@ArchTest static final ArchRule r1 = ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS;
@ArchTest static final ArchRule r2 = ObservabilityArchRules.NO_DIRECT_OTEL_EXPORTERS;
```

## Urna (ballot box) exclusion

With `SUMAK_OBSERVABILITY_MODE=urna` (or `ObservabilityConfig#asUrna()`) the library returns `OpenTelemetry.noop()`: no SDK, no sampler, no exporter even if an endpoint is set, no `traceparent`/`tracestate` injected or extracted, and `mdcScope` never writes `trace_id`/`span_id`. Keep `<urna>true</urna>` in the log encoder as well. Correlation uses only `correlation_id`.

## Safety

- Span names, string attributes, status descriptions and event attributes pass through the `LogSanitizer` rules before export; attributes with sensitive keys (token, cedula, ballot, photo, lat/lng, ...) are fully masked; `exception.message` and `exception.stacktrace` are always masked (class name only).
- Exporter failures log `WARN` at most once a minute and never throw; the span queue is bounded and drops on overflow. Telemetry loss never blocks business flow.
- Sampling decisions log at `DEBUG` only.

## Validation

`./gradlew :libs:sumak-observability:check` (unit, MDC, urna no-op, sanitization, sampler and ArchUnit positive/negative tests; synthetic data only; no Collector or AWS involved). Runtime behavior against a real Collector is `NOT_RUN` until SCRUM-193.
