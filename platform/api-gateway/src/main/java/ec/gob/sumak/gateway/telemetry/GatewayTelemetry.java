package ec.gob.sumak.gateway.telemetry;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;

/**
 * Gateway view of the shared OpenTelemetry standard (ADR-0008). The gateway is the public edge: it
 * never continues a client supplied {@code traceparent}; every request starts a new trace, and the
 * W3C {@code traceparent} sent to upstreams is derived from the gateway's own span. Span names and
 * attributes are fixed values (operation, route id, method, status); paths, queries, headers and
 * bodies never become attributes.
 */
public final class GatewayTelemetry {
  /** Exchange attribute holding the server span of the request. */
  public static final String SERVER_SPAN_ATTRIBUTE =
      GatewayTelemetry.class.getName() + ".SERVER_SPAN";

  /** Exchange attribute holding the client span of the upstream call, when there is one. */
  public static final String CLIENT_SPAN_ATTRIBUTE =
      GatewayTelemetry.class.getName() + ".CLIENT_SPAN";

  private static final Logger LOG = LoggerFactory.getLogger(GatewayTelemetry.class);

  private final OpenTelemetry openTelemetry;
  private final Tracer tracer;

  private GatewayTelemetry(OpenTelemetry openTelemetry, Tracer tracer) {
    this.openTelemetry = openTelemetry;
    this.tracer = tracer;
  }

  /** Production wiring: the instance built by {@code sumak-observability}. */
  public static GatewayTelemetry of(SumakObservability observability) {
    return new GatewayTelemetry(observability.openTelemetry(), observability.tracer());
  }

  /** Wiring over an explicit OpenTelemetry (tests with an in-memory exporter). */
  public static GatewayTelemetry of(OpenTelemetry openTelemetry) {
    return new GatewayTelemetry(openTelemetry, openTelemetry.getTracer("ec.gob.sumak.api-gateway"));
  }

  /** New root server span for a public request. */
  public Span startServer(String operation, String method, String correlationId) {
    Span span =
        tracer
            .spanBuilder("gateway " + operation)
            .setNoParent()
            .setSpanKind(SpanKind.SERVER)
            .setAttribute("sumak.operation", operation)
            .setAttribute("http.request.method", method)
            .setAttribute("correlation_id", correlationId)
            .startSpan();
    LOG.debug("server span started operation={}", operation);
    return span;
  }

  /** Client span for the call to an upstream, child of the request span. */
  public Span startClient(Span parent, String routeId, String method) {
    return tracer
        .spanBuilder("proxy " + routeId)
        .setParent(Context.root().with(parent))
        .setSpanKind(SpanKind.CLIENT)
        .setAttribute("peer.service", routeId)
        .setAttribute("http.request.method", method)
        .startSpan();
  }

  /** Writes the W3C {@code traceparent} (and {@code tracestate}) of {@code span} into headers. */
  public void inject(Span span, HttpHeaders headers) {
    openTelemetry
        .getPropagators()
        .getTextMapPropagator()
        .inject(
            Context.root().with(span), headers, (carrier, key, value) -> carrier.set(key, value));
  }

  /** MDC scope with {@code trace_id} and {@code span_id}; closes restoring the previous values. */
  public TraceMdc.Scope mdc(Span span) {
    return TraceMdc.open(span);
  }

  /** Marks the span with the final HTTP result using fixed values only. */
  public static void finish(Span span, int status, String errorCode) {
    span.setAttribute("http.response.status_code", (long) status);
    if (errorCode != null) {
      span.setAttribute("error_code", errorCode);
    }
    if (status >= 500) {
      span.setStatus(io.opentelemetry.api.trace.StatusCode.ERROR);
    }
  }
}
