# sumak-resilience

Shared resilience policies (SCRUM-214, Sprint 2, epic SCRUM-209): circuit breaker, timeout and retry with exponential backoff and jitter, plus a small composable decorator API. Plain Java 21 with SLF4J and the OpenTelemetry API; no framework.

Why not Resilience4j: the repo has no dependency policy that adds it and we need only three small policies. A hand-written library keeps the idempotency rule enforceable at build time, keeps the urna no-op under our control, and avoids a transitive tree. Trade-off: we maintain about 400 lines instead of reusing a mature library; if the needs grow (bulkhead, rate limiter, sliding-window breaker), revisit and adopt Resilience4j behind the same `Policy` interface.

## Pattern to class

| Pattern | Class |
|---|---|
| Decorator contract and composition (`outer.around(inner)`) | `Policy` |
| Circuit breaker (CLOSED, OPEN, HALF_OPEN) | `CircuitBreaker`, `CircuitBreakerConfig` |
| Timeout (virtual thread, interrupt, MDC and OTel context propagated) | `TimeoutPolicy` |
| Retry, exponential backoff, full jitter | `RetryPolicy`, `RetryConfig` |
| Idempotency declaration (retry only when `IDEMPOTENT`) | `Idempotency`, enforced in `RetryPolicy` and `ResiliencePipeline.Builder#retry` |
| Standard composition: retry > breaker > timeout | `ResiliencePipeline` |
| OTel events and counter `sumak.resilience.events` | `ResilienceTelemetry`, `ResilienceEvent` |
| Failures raised by policies | `CircuitOpenException`, `OperationTimeoutException`, `RetriesExhaustedException` |

## Usage

```kotlin
dependencies { implementation(project(":libs:sumak-resilience")) }
```

```java
SumakObservability obs = SumakObservability.create(ObservabilityConfig.fromSystemEnv("config-svc"));
ResiliencePipeline pipeline =
    ResiliencePipeline.builder("identity-lookup", Idempotency.IDEMPOTENT)
        .telemetry(ResilienceTelemetry.of(obs))
        .retry(RetryConfig.defaults())                  // 3 attempts, 100 ms x2, cap 2 s, full jitter
        .circuitBreaker(CircuitBreakerConfig.defaults()) // 5 failures, 30 s open, 2 trial calls
        .timeout(Duration.ofSeconds(2))                  // per attempt
        .build();
User user = pipeline.execute(() -> client.findUser(id));
```

Order is fixed, outermost first: retry, circuit breaker, timeout. Every attempt has its own timeout and counts for the breaker, and an open circuit is never retried. Custom stacks use `new TimeoutPolicy(..).around(..)` or any `Policy` implementation.

Declaring `Idempotency.NON_IDEMPOTENT` makes `retry(...)` throw `IllegalStateException` at build time (and `new RetryPolicy` throws `IllegalArgumentException`). Breaker and timeout remain available.

## Where to apply each pattern

| Pattern | Apply to | Do not apply to |
|---|---|---|
| Timeout | Every outbound call: gRPC between services, HTTP to webhooks (n8n, Telegram), database and broker calls without their own client timeout. Set it below the caller's own deadline | In-memory work; the operation must honour interruption, otherwise the thread is abandoned |
| Circuit breaker | One breaker per remote dependency (for example per downstream service or per webhook target) so a failing dependency fails fast instead of exhausting threads | Local calls; sharing one breaker across unrelated dependencies |
| Retry (backoff + jitter) | Reads, queries, idempotent upserts and calls guarded by an idempotency key, for transient failures (timeouts, 503, connection reset). Keep max 3 attempts | Anything declared `NON_IDEMPOTENT`: vote casting, payments, non-keyed creates. Never wrap retry around a breaker-less call to a dependency that is already overloaded |

Services and bounded modules do not depend on each other; each service adds this library as a technical `:libs:` dependency and configures its own pipelines.

## Urna (ballot box)

The urna must not emit traces. Create telemetry from an urna observability instance (`SUMAK_OBSERVABILITY_MODE=urna`) or use `ResilienceTelemetry.noop()`: no span events and no metrics are emitted. Logs keep only `correlation_id`; the library never writes `trace_id` or `span_id` itself. Prefer to avoid retry and shared breakers around ballot casting: a retried or rejected cast is a business decision, not a technical one.

## Logging and OpenTelemetry

- SLF4J with the four levels: breaker OPEN is `WARN`, HALF_OPEN and CLOSED are `INFO`, rejected calls and attempts are `DEBUG`, retry exhaustion and refused retry on non-idempotent operations are `ERROR` (with `error_code`). Fields use the JSON scheme of `sumak-logging` (`operation`, `duration_ms`, `error_code`).
- Only exception class names are logged, never messages, arguments or results. Policy names must match `[A-Za-z0-9._-]{1,64}` because they become log fields and metric labels.
- Telemetry uses the OTel API through `sumak-observability` only: span events `resilience.<event>` on the active span and counter `sumak.resilience.events` (labels `policy`, `operation`, `event`; low cardinality). Until the metrics SDK arrives (SCRUM-192) the counter is a no-op while span events work. No X-Ray, CloudWatch or Loki SDK.

## Validation

`./gradlew :libs:sumak-resilience:check`: unit tests (breaker state transitions with a controllable clock, retry limits, backoff, jitter, timeout, composition), OTel telemetry and urna no-op tests, ArchUnit (no System streams, no vendor SDKs, no OTel exporters or SDK, no framework) and a security test that sensitive exception messages never reach the logs. Synthetic data only. Runtime behaviour in a deployed service is `NOT_RUN`.
