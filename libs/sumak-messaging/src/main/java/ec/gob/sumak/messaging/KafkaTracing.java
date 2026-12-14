package ec.gob.sumak.messaging;

import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/** The tracing operations of the owning service that the shared Kafka code needs (ADR-0008). */
public record KafkaTracing(
    SpanStarter starter,
    Function<Span, TraceMdc.Scope> mdc,
    Consumer<BiConsumer<String, String>> injector) {

  /** Starts a span under the remote parent in {@code carrier} (may be null) or the current one. */
  @FunctionalInterface
  public interface SpanStarter {
    Span start(String name, SpanKind kind, Map<String, String> carrier);
  }

  static void fail(Span span, Throwable failure) {
    span.setStatus(StatusCode.ERROR);
    // Class name only: messages may echo input.
    span.setAttribute("error.type", failure.getClass().getName());
  }
}
