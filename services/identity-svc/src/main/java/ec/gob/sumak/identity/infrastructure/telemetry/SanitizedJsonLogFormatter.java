package ec.gob.sumak.identity.infrastructure.telemetry;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLogFormatter;
import org.springframework.core.env.Environment;

/**
 * One JSON object per line with an allowlist of fields. Other MDC entries, key-value pairs,
 * markers, message arguments and exception messages are dropped.
 */
public final class SanitizedJsonLogFormatter implements StructuredLogFormatter<ILoggingEvent> {
  private static final Set<String> KEY_VALUES =
      Set.of("operation", "outcome", "error_code", "duration_ms", "reason");
  private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}|\\d{1,12}");
  private static final Pattern TRACE_ID = Pattern.compile("[0-9a-f]{16,32}");
  private static final Pattern REQUEST_ID =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private static final int MAX_FRAMES = 20;
  private static final int MAX_CAUSES = 5;

  private final JsonWriter<Map<String, Object>> writer =
      JsonWriter.<Map<String, Object>>standard().withNewLineAtEnd();
  private final String service;
  private final String environment;
  private final String region;

  public SanitizedJsonLogFormatter(Environment properties) {
    this.service = properties.getProperty("spring.application.name", "identity-svc");
    this.environment = properties.getProperty("sumak.telemetry.environment", "unknown");
    this.region = properties.getProperty("sumak.telemetry.region", "unknown");
  }

  @Override
  public String format(ILoggingEvent event) {
    Map<String, Object> line = new LinkedHashMap<>();
    line.put("timestamp_utc", event.getInstant().toString());
    line.put("severity", event.getLevel().toString());
    line.put("service", service);
    line.put("environment", environment);
    line.put("region", region);
    line.put("logger", event.getLoggerName());
    line.put("message", LogRedactor.redact(event.getFormattedMessage()));
    var context = event.getMDCPropertyMap();
    putMatching(line, "trace_id", context.get("traceId"), TRACE_ID);
    putMatching(line, "span_id", context.get("spanId"), TRACE_ID);
    putMatching(line, "request_id", context.get("request_id"), REQUEST_ID);
    if (event.getKeyValuePairs() != null) {
      for (var pair : event.getKeyValuePairs()) {
        if (KEY_VALUES.contains(pair.key)
            && pair.value != null
            && CODE.matcher(pair.value.toString()).matches()) {
          line.put(pair.key, pair.value);
        }
      }
    }
    putException(line, event.getThrowableProxy());
    return writer.writeToString(line);
  }

  private static void putMatching(
      Map<String, Object> line, String field, String value, Pattern allowed) {
    if (value != null && allowed.matcher(value).matches()) {
      line.put(field, value);
    }
  }

  /** Types and frames only: exception messages routinely quote the offending values. */
  private static void putException(Map<String, Object> line, IThrowableProxy failure) {
    if (failure == null) {
      return;
    }
    var types = new ArrayList<String>();
    var frames = new ArrayList<String>();
    IThrowableProxy root = failure;
    for (var cause = failure;
        cause != null && types.size() < MAX_CAUSES;
        cause = cause.getCause()) {
      types.add(cause.getClassName());
      root = cause;
    }
    var trace = root.getStackTraceElementProxyArray();
    for (int index = 0; index < Math.min(trace.length, MAX_FRAMES); index++) {
      frames.add(trace[index].getStackTraceElement().toString());
    }
    line.put("exception_types", types);
    line.put("root_cause_frames", frames);
  }
}
