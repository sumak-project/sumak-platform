package ec.gob.sumak.ballot.adapter;

import java.util.Map;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0008: observability is a no-op in the urna. There is no SDK, exporter or instrumentation in
 * this module; this guard also refuses to start when an OpenTelemetry variable is injected, so the
 * platform cannot switch tracing on by configuration. Only variable names are reported, never
 * values.
 */
public final class UrnaObservabilityGuard {
  private static final Logger LOG = LoggerFactory.getLogger(UrnaObservabilityGuard.class);
  private static final String PREFIX = "OTEL_";
  private static final String SDK_DISABLED = "OTEL_SDK_DISABLED";

  private UrnaObservabilityGuard() {}

  public static void verify(Map<String, String> environment) {
    var offending = new TreeSet<String>();
    environment.forEach(
        (name, value) -> {
          if (name.startsWith(PREFIX)
              && value != null
              && !value.isBlank()
              && !(SDK_DISABLED.equals(name) && "true".equalsIgnoreCase(value.trim()))) {
            offending.add(name);
          }
        });
    if (!offending.isEmpty()) {
      LOG.atError()
          .addKeyValue("operation", "urna_observability_guard")
          .addKeyValue("error_code", "OBSERVABILITY_FORBIDDEN")
          .log("OpenTelemetry configuration is forbidden in the urna: {}", offending);
      throw new IllegalStateException(
          "OpenTelemetry is forbidden in the urna (ADR-0008); remove: "
              + String.join(", ", offending));
    }
    LOG.atInfo()
        .addKeyValue("operation", "urna_observability_guard")
        .log("observability disabled by design (ADR-0008): correlation_id only");
  }
}
