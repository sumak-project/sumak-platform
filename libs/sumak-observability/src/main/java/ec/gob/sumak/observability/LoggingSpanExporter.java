package ec.gob.sumak.observability;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Delegating exporter that logs failures (WARN, at most once a minute) and never throws, so a
 * Collector outage cannot break business operations (ADR-0008 consequences).
 */
final class LoggingSpanExporter implements SpanExporter {
  private static final Logger LOG = LoggerFactory.getLogger(LoggingSpanExporter.class);
  private static final long WARN_INTERVAL_NANOS = 60_000_000_000L;

  private final SpanExporter delegate;
  private final AtomicLong lastWarn = new AtomicLong(System.nanoTime() - WARN_INTERVAL_NANOS);

  LoggingSpanExporter(SpanExporter delegate) {
    this.delegate = delegate;
  }

  @Override
  public CompletableResultCode export(Collection<SpanData> spans) {
    CompletableResultCode result;
    try {
      result = delegate.export(spans);
    } catch (RuntimeException e) {
      warn(spans.size(), e.getClass().getSimpleName());
      return CompletableResultCode.ofFailure();
    }
    result.whenComplete(
        () -> {
          if (result.isSuccess()) {
            LOG.atDebug()
                .addKeyValue("operation", "export_spans")
                .log("Exported {} spans", spans.size());
          } else {
            warn(spans.size(), "export_failed");
          }
        });
    return result;
  }

  private void warn(int count, String reason) {
    long now = System.nanoTime();
    long last = lastWarn.get();
    if (now - last >= WARN_INTERVAL_NANOS && lastWarn.compareAndSet(last, now)) {
      LOG.atWarn()
          .addKeyValue("operation", "export_spans")
          .log(
              "OTLP export failed ({}); dropped {} spans, business flow unaffected", reason, count);
    } else {
      LOG.atDebug().addKeyValue("operation", "export_spans").log("OTLP export failed (throttled)");
    }
  }

  @Override
  public CompletableResultCode flush() {
    return delegate.flush();
  }

  @Override
  public CompletableResultCode shutdown() {
    return delegate.shutdown();
  }
}
