package ec.gob.sumak.observability;

import ec.gob.sumak.logging.LogSanitizer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.common.Value;
import io.opentelemetry.api.logs.Severity;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.logs.data.Body;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.resources.Resource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Last line of defence for exported logs (ADR-0008): the body and string attributes go through
 * {@link LogSanitizer}; exception message and stack trace are masked entirely, like {@link
 * SanitizingSpanExporter}. A record that cannot be sanitized is exported with a masked body.
 */
final class SanitizingLogRecordExporter implements LogRecordExporter {
  private static final Logger LOG = LoggerFactory.getLogger(SanitizingLogRecordExporter.class);
  private static final String EXCEPTION_MESSAGE = "exception.message";
  private static final String EXCEPTION_STACKTRACE = "exception.stacktrace";

  private final LogRecordExporter delegate;

  SanitizingLogRecordExporter(LogRecordExporter delegate) {
    this.delegate = delegate;
  }

  @Override
  public CompletableResultCode export(Collection<LogRecordData> logs) {
    List<LogRecordData> clean = new ArrayList<>(logs.size());
    for (LogRecordData log : logs) {
      clean.add(sanitize(log));
    }
    LOG.atDebug()
        .addKeyValue("operation", "otel_log_export")
        .log("exporting {} sanitized log records", clean.size());
    return delegate.export(clean);
  }

  @Override
  public CompletableResultCode flush() {
    return delegate.flush();
  }

  @Override
  public CompletableResultCode shutdown() {
    return delegate.shutdown();
  }

  static LogRecordData sanitize(LogRecordData in) {
    String body;
    Attributes attributes;
    try {
      Value<?> raw = in.getBodyValue();
      body = raw == null ? "" : LogSanitizer.sanitize(raw.asString());
      attributes = sanitizeAttributes(in.getAttributes());
    } catch (RuntimeException e) {
      LOG.atWarn()
          .addKeyValue("operation", "otel_log_sanitize")
          .addKeyValue("error_code", "OTEL_LOG_SANITIZE_FAILED")
          .log("log record could not be sanitized; masking ({})", e.getClass().getSimpleName());
      body = LogSanitizer.MASK;
      attributes = Attributes.empty();
    }
    return new Sanitized(in, body, attributes);
  }

  private static Attributes sanitizeAttributes(Attributes in) {
    AttributesBuilder out = Attributes.builder();
    in.forEach(
        (key, value) -> {
          String name = key.getKey();
          if (name.equals(EXCEPTION_MESSAGE) || name.equals(EXCEPTION_STACKTRACE)) {
            out.put(AttributeKey.stringKey(name), LogSanitizer.MASK);
          } else if (value instanceof String s) {
            out.put(AttributeKey.stringKey(name), LogSanitizer.sanitize(s));
          } else {
            putUnchecked(out, key, value);
          }
        });
    return out.build();
  }

  @SuppressWarnings("unchecked")
  private static void putUnchecked(AttributesBuilder out, AttributeKey<?> key, Object value) {
    out.put((AttributeKey<Object>) key, value);
  }

  private record Sanitized(LogRecordData delegate, String bodyText, Attributes attributes)
      implements LogRecordData {
    @Override
    public Resource getResource() {
      return delegate.getResource();
    }

    @Override
    public InstrumentationScopeInfo getInstrumentationScopeInfo() {
      return delegate.getInstrumentationScopeInfo();
    }

    @Override
    public long getTimestampEpochNanos() {
      return delegate.getTimestampEpochNanos();
    }

    @Override
    public long getObservedTimestampEpochNanos() {
      return delegate.getObservedTimestampEpochNanos();
    }

    @Override
    public SpanContext getSpanContext() {
      return delegate.getSpanContext();
    }

    @Override
    public Severity getSeverity() {
      return delegate.getSeverity();
    }

    @Override
    public String getSeverityText() {
      return delegate.getSeverityText();
    }

    @Override
    @SuppressWarnings("deprecation")
    public Body getBody() {
      return Body.string(bodyText);
    }

    @Override
    public Value<?> getBodyValue() {
      return Value.of(bodyText);
    }

    @Override
    public Attributes getAttributes() {
      return attributes;
    }

    @Override
    public int getTotalAttributeCount() {
      return delegate.getTotalAttributeCount();
    }

    @Override
    public String getEventName() {
      return delegate.getEventName();
    }
  }
}
