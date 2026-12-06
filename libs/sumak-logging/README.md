# sumak-logging

Shared logging standard (SCRUM-184, AGENTS.md "Logging standard"). SLF4J API at call sites, Logback JSON output, no Spring dependency.

## Output

One JSON object per line. Fields, in order (optional ones are omitted when absent):

`timestamp` (UTC ISO-8601), `level`, `service`, `version`, `environment`, `message`, `correlation_id`, `trace_id`, `span_id`, `operation`, `duration_ms`, `error_code`.

- Levels: `DEBUG`, `INFO`, `WARN`, `ERROR` only (TRACE maps to DEBUG; no FATAL; critical = `ERROR` + a `severity` value in the message/ticket convention).
- `correlation_id`, `trace_id`/`traceId`, `span_id`/`spanId`, `operation`, `duration_ms`, `error_code` are read from MDC or SLF4J key-value pairs; values failing format checks are dropped; other MDC entries are never emitted.
- Messages pass through `LogSanitizer` (JWT, bearer tokens, cedula/RUC, passwords/secrets/keys, URL query signatures, exact coordinates, ballot/vote/photo fields). Exceptions are reduced to class names (messages and stack frames can quote values).
- Urna (ballot box): `<urna>true</urna>` omits `trace_id` and `span_id`.

## Adopt in a service

```kotlin
dependencies {
    implementation(project(":libs:sumak-logging"))                    // see note below
    testImplementation(testFixtures(project(":libs:sumak-logging")))  // ArchUnit rules
}
```

`logback.xml`:

```xml
<appender name="JSON" class="ch.qos.logback.core.ConsoleAppender">
  <encoder class="ec.gob.sumak.logging.SumakJsonEncoder">
    <service>identity-svc</service><version>${APP_VERSION:-unknown}</version>
    <environment>${SUMAK_ENV:-dev}</environment>
    <urna>false</urna>
  </encoder>
</appender>
```

Entry points (HTTP filter, gRPC interceptor, event consumer, job):

```java
try (var scope = CorrelationId.open(inboundHeaderOrNull)) { // header x-correlation-id
  log.atInfo().addKeyValue("operation", "link_user").log("started");
}
```

`CorrelationId.open` generates a UUID when the inbound id is absent or malformed and restores the previous value on close. Outbound calls forward `CorrelationId.current()`.

Architecture guard in a service: `@ArchTest static final ArchRule r = LoggingArchRules.NO_SYSTEM_STREAMS;` (also `NO_PRINT_STACK_TRACE`, `NO_JAVA_UTIL_LOGGING`).

Note: `architectureBoundaryCheck` rejects production `project(...)` dependencies between bounded modules. Adopting tickets (SCRUM-185..188) must decide between a published artifact and a documented exception for this shared library.

## Validation

`./gradlew :libs:sumak-logging:check` (unit, sanitizer, MDC, ArchUnit, security tests; synthetic data only). Technical logs never replace business audit records.
