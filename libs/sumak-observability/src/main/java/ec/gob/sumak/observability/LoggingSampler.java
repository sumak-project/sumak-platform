package ec.gob.sumak.observability;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Delegating sampler that logs each decision at DEBUG (never span names or attributes). */
final class LoggingSampler implements Sampler {
  private static final Logger LOG = LoggerFactory.getLogger(LoggingSampler.class);
  private final Sampler delegate;

  LoggingSampler(Sampler delegate) {
    this.delegate = delegate;
  }

  @Override
  public SamplingResult shouldSample(
      Context parentContext,
      String traceId,
      String name,
      SpanKind spanKind,
      Attributes attributes,
      List<LinkData> parentLinks) {
    SamplingResult result =
        delegate.shouldSample(parentContext, traceId, name, spanKind, attributes, parentLinks);
    if (LOG.isDebugEnabled()) {
      LOG.atDebug()
          .addKeyValue("operation", "sampling_decision")
          .log("Sampling decision {}", result.getDecision());
    }
    return result;
  }

  @Override
  public String getDescription() {
    return delegate.getDescription();
  }
}
