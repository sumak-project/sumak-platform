package ec.gob.sumak.messaging;

import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.SpanKind;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;

/** Technical handling shared by the record processors: tracing, correlation and digest. */
public final class ConsumedRecords {
  private ConsumedRecords() {}

  /**
   * Runs {@code handler} under a CONSUMER span and the correlation id of the record.
   *
   * @param log logger of the owning processor
   */
  public static <D extends Enum<D>> D process(
      ConsumerRecord<String, byte[]> record,
      KafkaTracing tracing,
      Logger log,
      String operation,
      Supplier<D> handler) {
    var span =
        tracing
            .starter()
            .start(record.topic() + " process", SpanKind.CONSUMER, traceCarrier(record));
    span.setAttribute("messaging.system", "kafka");
    span.setAttribute("messaging.destination.name", record.topic());
    span.setAttribute("messaging.operation", "process");
    span.setAttribute("messaging.kafka.partition", record.partition());
    span.setAttribute("messaging.kafka.offset", record.offset());
    try (var traceScope = tracing.mdc().apply(span);
        var correlation = CorrelationId.open(header(record, CorrelationId.HEADER))) {
      log.atInfo()
          .addKeyValue("operation", operation)
          .log("Record received partition={} offset={}", record.partition(), record.offset());
      D decision = handler.get();
      span.setAttribute("sumak.decision", decision.name());
      return decision;
    } catch (RuntimeException failure) {
      KafkaTracing.fail(span, failure);
      throw failure;
    } finally {
      span.end();
    }
  }

  /** Hex SHA-256 of the raw bytes; a missing value digests as empty. */
  public static String sha256(byte[] raw) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(raw == null ? new byte[0] : raw));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable", impossible);
    }
  }

  private static Map<String, String> traceCarrier(ConsumerRecord<String, byte[]> record) {
    var carrier = new HashMap<String, String>();
    for (String name : new String[] {"traceparent", "tracestate"}) {
      String value = header(record, name);
      if (value != null) {
        carrier.put(name, value);
      }
    }
    return carrier;
  }

  private static String header(ConsumerRecord<String, byte[]> record, String name) {
    Header header = record.headers().lastHeader(name);
    return header == null || header.value() == null
        ? null
        : new String(header.value(), StandardCharsets.UTF_8);
  }
}
