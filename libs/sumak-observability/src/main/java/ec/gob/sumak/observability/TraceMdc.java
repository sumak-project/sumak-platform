package ec.gob.sumak.observability;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import org.slf4j.MDC;

/**
 * Puts the active span ids into the MDC with the exact keys read by {@code sumak-logging}. Ids are
 * set only when a valid span context is active; the previous values are restored on close.
 */
public final class TraceMdc {
  public static final String TRACE_ID_KEY = "trace_id";
  public static final String SPAN_ID_KEY = "span_id";

  private TraceMdc() {}

  public static Scope open(Span span) {
    String previousTrace = MDC.get(TRACE_ID_KEY);
    String previousSpan = MDC.get(SPAN_ID_KEY);
    SpanContext ctx = span == null ? SpanContext.getInvalid() : span.getSpanContext();
    if (ctx.isValid()) {
      MDC.put(TRACE_ID_KEY, ctx.getTraceId());
      MDC.put(SPAN_ID_KEY, ctx.getSpanId());
    }
    return new Scope(previousTrace, previousSpan);
  }

  public static final class Scope implements AutoCloseable {
    private final String previousTrace;
    private final String previousSpan;

    private Scope(String previousTrace, String previousSpan) {
      this.previousTrace = previousTrace;
      this.previousSpan = previousSpan;
    }

    @Override
    public void close() {
      restore(TRACE_ID_KEY, previousTrace);
      restore(SPAN_ID_KEY, previousSpan);
    }

    private static void restore(String key, String previous) {
      if (previous == null) {
        MDC.remove(key);
      } else {
        MDC.put(key, previous);
      }
    }
  }
}
