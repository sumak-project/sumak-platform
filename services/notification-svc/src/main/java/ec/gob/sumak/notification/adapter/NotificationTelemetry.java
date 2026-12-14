package ec.gob.sumak.notification.adapter;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapSetter;
import java.util.Map;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tracing helper of the adapters (ADR-0008). Spans carry only technical attributes: never a token,
 * URL, payload or profile value. Without an explicit {@link SumakObservability} the helper is a
 * no-op (no exporter), so unit tests and the migration job need no collector.
 */
public final class NotificationTelemetry {
  public static final String SERVICE_NAME = "notification-svc";
  private static final Logger LOG = LoggerFactory.getLogger(NotificationTelemetry.class);
  private static final NotificationTelemetry DISABLED =
      new NotificationTelemetry(OpenTelemetry.noop(), true);
  private static final TextMapGetter<Map<String, String>> GETTER =
      new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Map<String, String> carrier) {
          return carrier.keySet();
        }

        @Override
        public String get(Map<String, String> carrier, String key) {
          return carrier == null ? null : carrier.get(key);
        }
      };

  private final OpenTelemetry openTelemetry;
  private final boolean noop;

  /** {@code noop} (urna mode or no SDK) never writes trace ids to the MDC. */
  public NotificationTelemetry(OpenTelemetry openTelemetry, boolean noop) {
    this.openTelemetry = openTelemetry;
    this.noop = noop;
  }

  public static NotificationTelemetry of(SumakObservability observability) {
    return new NotificationTelemetry(observability.openTelemetry(), observability.isNoop());
  }

  public static NotificationTelemetry noop() {
    return DISABLED;
  }

  /** Starts a span under the remote parent in {@code carrier} (may be null) or the current one. */
  public Span start(String name, SpanKind kind, Map<String, String> carrier) {
    var builder =
        openTelemetry.getTracer("ec.gob.sumak." + SERVICE_NAME).spanBuilder(name).setSpanKind(kind);
    if (carrier != null && !carrier.isEmpty()) {
      var parent =
          openTelemetry
              .getPropagators()
              .getTextMapPropagator()
              .extract(Context.root(), carrier, GETTER);
      builder.setParent(parent);
    }
    var span = builder.startSpan();
    LOG.atDebug().addKeyValue("operation", name).log("span started");
    return span;
  }

  /** MDC scope so logs inside carry {@code trace_id} and {@code span_id}. */
  public TraceMdc.Scope mdc(Span span) {
    return TraceMdc.open(noop ? null : span);
  }

  /** Adds {@code traceparent}/{@code tracestate} of the current context through {@code header}. */
  public void inject(BiConsumer<String, String> header) {
    TextMapSetter<BiConsumer<String, String>> setter =
        (carrier, key, value) -> carrier.accept(key, value);
    openTelemetry.getPropagators().getTextMapPropagator().inject(Context.current(), header, setter);
  }

  public static void fail(Span span, Throwable failure) {
    span.setStatus(StatusCode.ERROR);
    // Class name only: messages may echo input.
    span.setAttribute("error.type", failure.getClass().getName());
  }
}
