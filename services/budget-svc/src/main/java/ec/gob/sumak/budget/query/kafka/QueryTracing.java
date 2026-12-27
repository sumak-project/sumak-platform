package ec.gob.sumak.budget.query.kafka;

import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.Map;

/** Builds the consumer tracing from the OpenTelemetry SDK; spans go to the Collector only. */
final class QueryTracing {
  private static final String SCOPE = "ec.gob.sumak.budget-svc.query";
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

  private QueryTracing() {}

  static KafkaTracing noop() {
    return create(OpenTelemetry.noop(), true);
  }

  static KafkaTracing of(SumakObservability observability) {
    return create(observability.openTelemetry(), observability.isNoop());
  }

  private static KafkaTracing create(OpenTelemetry telemetry, boolean noop) {
    return new KafkaTracing(
        (name, kind, carrier) -> {
          var builder = telemetry.getTracer(SCOPE).spanBuilder(name).setSpanKind(kind);
          if (carrier != null && !carrier.isEmpty()) {
            builder.setParent(
                telemetry
                    .getPropagators()
                    .getTextMapPropagator()
                    .extract(Context.root(), carrier, GETTER));
          }
          return builder.startSpan();
        },
        span -> TraceMdc.open(noop ? null : span),
        header -> {});
  }
}
