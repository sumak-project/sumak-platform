package ec.gob.sumak.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.LayoutBase;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Emits one JSON object per line with the SUMAK field set: timestamp, level, service, version,
 * environment, message, correlation_id, trace_id, span_id, operation, duration_ms, error_code.
 * Optional fields are omitted when absent. Only these MDC entries are read; everything else is
 * dropped. Levels are DEBUG, INFO, WARN and ERROR (TRACE maps to DEBUG; there is no FATAL).
 *
 * <p>Urna (ballot box) services set {@code urna=true}: trace_id and span_id are never emitted.
 */
public class SumakJsonLayout extends LayoutBase<ILoggingEvent> {
  private static final Pattern ID = Pattern.compile("[0-9A-Za-z._-]{1,64}");
  private static final Pattern CODE = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,63}");
  private static final Pattern NUMBER = Pattern.compile("\\d{1,12}");

  private String service = "unknown";
  private String version = "unknown";
  private String environment = "unknown";
  private boolean urna;

  public void setService(String service) {
    this.service = service;
  }

  public void setVersion(String version) {
    this.version = version;
  }

  public void setEnvironment(String environment) {
    this.environment = environment;
  }

  /** When true, trace_id and span_id are omitted (ballot box exception). */
  public void setUrna(boolean urna) {
    this.urna = urna;
  }

  @Override
  public String doLayout(ILoggingEvent event) {
    Map<String, String> mdc = event.getMDCPropertyMap();
    StringBuilder out = new StringBuilder(256).append('{');
    field(out, "timestamp", event.getInstant().toString());
    field(out, "level", level(event.getLevel()));
    field(out, "service", service);
    field(out, "version", version);
    field(out, "environment", environment);
    field(out, "message", message(event));
    optional(out, "correlation_id", pick(event, mdc, "correlation_id"), ID);
    if (!urna) {
      optional(out, "trace_id", pick(event, mdc, "trace_id", "traceId"), ID);
      optional(out, "span_id", pick(event, mdc, "span_id", "spanId"), ID);
    }
    optional(out, "operation", pick(event, mdc, "operation"), CODE);
    optional(out, "duration_ms", pick(event, mdc, "duration_ms"), NUMBER);
    optional(out, "error_code", pick(event, mdc, "error_code"), CODE);
    return out.append("}\n").toString();
  }

  static String level(Level level) {
    if (level.isGreaterOrEqual(Level.ERROR)) {
      return "ERROR";
    }
    if (level.equals(Level.WARN)) {
      return "WARN";
    }
    return level.equals(Level.INFO) ? "INFO" : "DEBUG";
  }

  /** Sanitized message plus exception class names only: exception messages quote values. */
  private static String message(ILoggingEvent event) {
    StringBuilder text = new StringBuilder();
    String formatted = LogSanitizer.sanitize(event.getFormattedMessage());
    text.append(formatted == null ? "" : formatted);
    IThrowableProxy throwable = event.getThrowableProxy();
    for (int depth = 0; throwable != null && depth < 5; depth++) {
      text.append(depth == 0 ? " [exception=" : " <- ").append(throwable.getClassName());
      throwable = throwable.getCause();
    }
    if (event.getThrowableProxy() != null) {
      text.append(']');
    }
    return text.toString();
  }

  private static String pick(ILoggingEvent event, Map<String, String> mdc, String... keys) {
    if (event.getKeyValuePairs() != null) {
      for (var pair : event.getKeyValuePairs()) {
        for (String key : keys) {
          if (key.equals(pair.key) && pair.value != null) {
            return pair.value.toString();
          }
        }
      }
    }
    for (String key : keys) {
      String value = mdc.get(key);
      if (value != null) {
        return value;
      }
    }
    return null;
  }

  private static void optional(StringBuilder out, String name, String value, Pattern allowed) {
    if (value != null && allowed.matcher(value).matches()) {
      field(out, name, value);
    }
  }

  private static void field(StringBuilder out, String name, String value) {
    if (out.length() > 1) {
      out.append(',');
    }
    out.append('"').append(name).append("\":\"");
    escape(out, value);
    out.append('"');
  }

  private static void escape(StringBuilder out, String value) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
  }
}
