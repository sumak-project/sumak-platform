package ec.gob.sumak.observability;

import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;

/** Copies the SUMAK {@code correlation_id} (MDC) onto every new span as an attribute. */
final class CorrelationSpanProcessor implements SpanProcessor {
  @Override
  public void onStart(Context parentContext, ReadWriteSpan span) {
    String id = CorrelationId.current();
    if (id != null) {
      span.setAttribute(CorrelationId.MDC_KEY, id);
    }
  }

  @Override
  public boolean isStartRequired() {
    return true;
  }

  @Override
  public void onEnd(ReadableSpan span) {}

  @Override
  public boolean isEndRequired() {
    return false;
  }
}
