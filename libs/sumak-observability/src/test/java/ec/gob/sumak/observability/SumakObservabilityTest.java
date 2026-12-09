package ec.gob.sumak.observability;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class SumakObservabilityTest {
  private static final String PARENT_TRACE = "0af7651916cd43dd8448eb211c80319c";
  private static final String PARENT_SPAN = "b7ad6b7169203331";

  private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
  private SumakObservability obs;

  @AfterEach
  void tearDown() {
    if (obs != null) {
      obs.close();
    }
    MDC.clear();
  }

  private static ObservabilityConfig config(Map<String, String> extra) {
    Map<String, String> env = new HashMap<>(extra);
    env.putIfAbsent("SUMAK_ENV", "qa");
    env.putIfAbsent("APP_VERSION", "2.0.1");
    return ObservabilityConfig.fromEnv(env, "identity-svc");
  }

  private SpanData onlySpan() {
    obs.flush();
    List<SpanData> spans = exporter.getFinishedSpanItems();
    assertThat(spans).hasSize(1);
    return spans.get(0);
  }

  @Test
  void exportedSpansCarryTheCommonResourceAttributes() {
    obs = SumakObservability.create(config(Map.of()), exporter);
    obs.tracer().spanBuilder("op").startSpan().end();
    SpanData span = onlySpan();
    assertThat(span.getResource().getAttribute(SumakObservability.SERVICE_NAME))
        .isEqualTo("identity-svc");
    assertThat(span.getResource().getAttribute(SumakObservability.SERVICE_VERSION))
        .isEqualTo("2.0.1");
    assertThat(span.getResource().getAttribute(SumakObservability.DEPLOYMENT_ENVIRONMENT))
        .isEqualTo("qa");
  }

  @Test
  void resourceDefaultsWhenNothingIsConfigured() {
    ObservabilityConfig c = ObservabilityConfig.fromEnv(Map.of(), "svc");
    var resource = SumakObservability.resource(c);
    assertThat(resource.getAttribute(SumakObservability.SERVICE_NAME)).isEqualTo("svc");
    assertThat(resource.getAttribute(SumakObservability.SERVICE_VERSION)).isEqualTo("unknown");
    assertThat(resource.getAttribute(SumakObservability.DEPLOYMENT_ENVIRONMENT)).isEqualTo("dev");
  }

  @Test
  void defaultSamplingKeepsEveryRootTraceInEveryEnvironment() {
    for (String env : new String[] {"dev", "qa", "prod"}) {
      InMemorySpanExporter perEnv = InMemorySpanExporter.create();
      obs = SumakObservability.create(config(Map.of("SUMAK_ENV", env)), perEnv);
      for (int i = 0; i < 20; i++) {
        obs.tracer().spanBuilder("op").startSpan().end();
      }
      obs.flush();
      assertThat(perEnv.getFinishedSpanItems()).as(env).hasSize(20);
      obs.close();
    }
  }

  @Test
  void ratioZeroDropsRootSpansButParentBasedKeepsSampledParents() {
    obs = SumakObservability.create(config(Map.of("OTEL_TRACES_SAMPLER_ARG", "0")), exporter);
    obs.tracer().spanBuilder("root").startSpan().end();
    obs.flush();
    assertThat(exporter.getFinishedSpanItems()).isEmpty();

    SpanContext remote =
        SpanContext.createFromRemoteParent(
            PARENT_TRACE, PARENT_SPAN, TraceFlags.getSampled(), TraceState.getDefault());
    Context parent = Context.root().with(Span.wrap(remote));
    obs.tracer().spanBuilder("child").setParent(parent).startSpan().end();
    SpanData child = onlySpan();
    assertThat(child.getTraceId()).isEqualTo(PARENT_TRACE);
  }

  @Test
  void invalidRatioFallsBackToFullSampling() {
    obs = SumakObservability.create(config(Map.of("OTEL_TRACES_SAMPLER_ARG", "garbage")), exporter);
    assertThat(obs.config().samplingRatio()).isEqualTo(1.0d);
    obs.tracer().spanBuilder("op").startSpan().end();
    onlySpan();
  }

  @Test
  void mdcReceivesTraceAndSpanIdsOnlyWhileASpanIsActive() {
    obs = SumakObservability.create(config(Map.of()), exporter);
    assertThat(MDC.get(TraceMdc.TRACE_ID_KEY)).isNull();
    Span span = obs.tracer().spanBuilder("op").startSpan();
    try (var ignored = obs.mdcScope(span)) {
      assertThat(MDC.get("trace_id")).isEqualTo(span.getSpanContext().getTraceId());
      assertThat(MDC.get("span_id")).isEqualTo(span.getSpanContext().getSpanId());
    }
    assertThat(MDC.get("trace_id")).isNull();
    assertThat(MDC.get("span_id")).isNull();
    span.end();
  }

  @Test
  void mdcIsUntouchedWithoutAValidSpanAndPreviousValuesAreRestored() {
    try (var ignored = TraceMdc.open(Span.getInvalid())) {
      assertThat(MDC.get("trace_id")).isNull();
    }
    MDC.put("trace_id", "previous");
    obs = SumakObservability.create(config(Map.of()), exporter);
    Span span = obs.tracer().spanBuilder("op").startSpan();
    try (var ignored = obs.mdcScope(span)) {
      assertThat(MDC.get("trace_id")).isNotEqualTo("previous");
    }
    assertThat(MDC.get("trace_id")).isEqualTo("previous");
    span.end();
  }

  @Test
  void correlationIdBecomesASpanAttribute() {
    obs = SumakObservability.create(config(Map.of()), exporter);
    try (var ignored = CorrelationId.open("corr-12345678")) {
      obs.tracer().spanBuilder("op").startSpan().end();
    }
    SpanData span = onlySpan();
    assertThat(
            span.getAttributes()
                .get(io.opentelemetry.api.common.AttributeKey.stringKey("correlation_id")))
        .isEqualTo("corr-12345678");
  }

  @Test
  void standardModeInjectsW3cTraceContext() {
    obs = SumakObservability.create(config(Map.of()), exporter);
    Span span = obs.tracer().spanBuilder("op").startSpan();
    Map<String, String> headers = new HashMap<>();
    obs.openTelemetry()
        .getPropagators()
        .getTextMapPropagator()
        .inject(Context.root().with(span), headers, Map::put);
    assertThat(headers).containsKey("traceparent");
    span.end();
  }

  @Test
  void urnaModeIsAHardNoOp() {
    ObservabilityConfig urna =
        config(Map.of("OTEL_EXPORTER_OTLP_ENDPOINT", "http://collector:4317")).asUrna();
    obs = SumakObservability.create(urna, exporter);
    assertThat(obs.isNoop()).isTrue();
    assertThat(obs.hasExporter()).isFalse();

    Span span = obs.tracer().spanBuilder("vote").startSpan();
    assertThat(span.getSpanContext().isValid()).isFalse();
    span.end();
    obs.flush();
    assertThat(exporter.getFinishedSpanItems()).isEmpty();

    // Even a valid foreign span must never reach the MDC in urna mode.
    SpanContext valid =
        SpanContext.create(
            PARENT_TRACE, PARENT_SPAN, TraceFlags.getSampled(), TraceState.getDefault());
    try (var ignored = obs.mdcScope(Span.wrap(valid))) {
      assertThat(MDC.get("trace_id")).isNull();
      assertThat(MDC.get("span_id")).isNull();
    }
  }

  @Test
  void urnaModeNeitherInjectsNorExtractsTraceContext() {
    obs = SumakObservability.create(config(Map.of()).asUrna(), exporter);
    var propagator = obs.openTelemetry().getPropagators().getTextMapPropagator();
    assertThat(propagator.fields()).isEmpty();

    SpanContext valid =
        SpanContext.create(
            PARENT_TRACE, PARENT_SPAN, TraceFlags.getSampled(), TraceState.getDefault());
    Map<String, String> outbound = new HashMap<>();
    propagator.inject(Context.root().with(Span.wrap(valid)), outbound, Map::put);
    assertThat(outbound).isEmpty();

    Map<String, String> inbound =
        Map.of("traceparent", "00-" + PARENT_TRACE + "-" + PARENT_SPAN + "-01");
    Context extracted =
        propagator.extract(
            Context.root(),
            inbound,
            new io.opentelemetry.context.propagation.TextMapGetter<Map<String, String>>() {
              @Override
              public Iterable<String> keys(Map<String, String> c) {
                return c.keySet();
              }

              @Override
              public String get(Map<String, String> c, String key) {
                return c == null ? null : c.get(key);
              }
            });
    assertThat(Span.fromContext(extracted).getSpanContext().isValid()).isFalse();
  }

  @Test
  void unknownModeFromEnvironmentAlsoYieldsTheNoOp() {
    obs =
        SumakObservability.create(
            ObservabilityConfig.fromEnv(Map.of("SUMAK_OBSERVABILITY_MODE", "oops"), "svc"),
            exporter);
    assertThat(obs.isNoop()).isTrue();
  }

  @Test
  void exporterExistsOnlyWhenAValidCollectorEndpointIsConfigured() {
    obs = SumakObservability.create(config(Map.of()));
    assertThat(obs.hasExporter()).isFalse();
    obs.close();

    obs = SumakObservability.create(config(Map.of("OTEL_EXPORTER_OTLP_ENDPOINT", "http://x:4317")));
    assertThat(obs.hasExporter()).isTrue();
    obs.close();

    obs =
        SumakObservability.create(
            config(
                Map.of(
                    "OTEL_EXPORTER_OTLP_ENDPOINT", "http://x:4318",
                    "OTEL_EXPORTER_OTLP_PROTOCOL", "http/protobuf")));
    assertThat(obs.hasExporter()).isTrue();
    obs.close();

    obs =
        SumakObservability.create(
            config(Map.of("OTEL_EXPORTER_OTLP_ENDPOINT", "http://user:pw@x:4317")));
    assertThat(obs.hasExporter()).isFalse();
  }

  @Test
  void spansStillWorkWhenTheCollectorIsUnreachable() {
    obs =
        SumakObservability.create(
            config(Map.of("OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:1")));
    Span span = obs.tracer().spanBuilder("op").startSpan();
    assertThat(span.getSpanContext().isValid()).isTrue();
    span.end();
    obs.flush();
  }
}
