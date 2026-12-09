package ec.gob.sumak.identity.infrastructure.telemetry;

import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs a unit of work inside one OpenTelemetry span (ADR-0008). Only caller-supplied constant
 * attributes and the failure class name are recorded: never the exception message, SQL text,
 * payloads or identifiers, because those may carry sensitive data.
 */
public final class Spans {
  static final String INSTRUMENTATION = "ec.gob.sumak.identity-svc";

  private static final Logger LOG = LoggerFactory.getLogger(Spans.class);

  private Spans() {}

  public static <T> T run(
      OpenTelemetry telemetry,
      String name,
      SpanKind kind,
      Attributes attributes,
      Supplier<T> work) {
    Objects.requireNonNull(work, "work");
    Span span =
        telemetry
            .getTracer(INSTRUMENTATION)
            .spanBuilder(name)
            .setSpanKind(kind)
            .setAllAttributes(attributes)
            .startSpan();
    LOG.atDebug().addKeyValue("operation", name).log("span started");
    try (var scope = span.makeCurrent();
        var mdc = TraceMdc.open(span)) {
      return work.get();
    } catch (RuntimeException | Error failure) {
      span.setStatus(StatusCode.ERROR);
      span.setAttribute("error.type", failure.getClass().getName());
      LOG.atDebug()
          .addKeyValue("operation", name)
          .addKeyValue("error_code", failure.getClass().getSimpleName())
          .log("span failed");
      throw failure;
    } finally {
      span.end();
    }
  }
}
