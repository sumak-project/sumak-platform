package ec.gob.sumak.citizen.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.adapter.TestTelemetry;
import ec.gob.sumak.citizen.application.ApplyOutcome;
import ec.gob.sumak.citizen.application.EventIntegrityException;
import ec.gob.sumak.citizen.application.IdentityLinkedUseCase;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.logging.LogCapture;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.RetryConfig;
import io.opentelemetry.api.trace.SpanKind;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Fake broker (MockConsumer) and fake use case: ordering of apply, commit and quarantine. */
class IdentityLinkedConsumerTest {
  private static final String TOPIC = "dev.sumak.identity.restricted.v1";
  private static final TopicPartition PARTITION = new TopicPartition(TOPIC, 0);
  private static final UUID ACCOUNT = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
  private static final String PII_LIKE = "0102030405";

  private static final Policy PASSTHROUGH =
      new Policy() {
        @Override
        public <T> T execute(java.util.function.Supplier<T> operation) {
          return operation.get();
        }
      };

  private final List<String> journal = new ArrayList<>();
  private final List<DeadLetter> deadLetters = new ArrayList<>();
  private boolean deadLetterDown;
  private MockConsumer<String, byte[]> broker;
  private LogCapture logs;
  private TestTelemetry otel;
  private MutableClock clock;
  private IdentityLinkedUseCase useCase;
  private int attempts;

  /** Journal-recording consumer wrapper: commits show up in the same list as applies. */
  private MockConsumer<String, byte[]> newBroker() {
    var mock =
        new MockConsumer<String, byte[]>("earliest") {
          @Override
          public synchronized void commitSync(
              java.util.Map<TopicPartition, org.apache.kafka.clients.consumer.OffsetAndMetadata>
                  offsets) {
            super.commitSync(offsets);
            journal.add("commit:" + offsets.get(PARTITION).offset());
          }
        };
    mock.assign(List.of(PARTITION));
    mock.updateBeginningOffsets(java.util.Map.of(PARTITION, 0L));
    return mock;
  }

  @BeforeEach
  void setUp() {
    logs = new LogCapture();
    otel = new TestTelemetry();
    clock = new MutableClock();
    broker = newBroker();
    useCase =
        event -> {
          journal.add("apply:" + event.aggregateVersion());
          return ApplyOutcome.APPLIED;
        };
  }

  @AfterEach
  void tearDown() {
    logs.close();
    otel.close();
  }

  private IdentityLinkedConsumer consumer(Policy policy, CitizenTelemetry telemetry) {
    DeadLetterPublisher publisher =
        letter -> {
          if (deadLetterDown) {
            throw new DeadLetterPublisher.DeadLetterException(new RuntimeException("down"));
          }
          journal.add("dlq:" + letter.errorCode());
          deadLetters.add(letter);
        };
    return new IdentityLinkedConsumer(
        broker,
        new IdentityLinkedProcessor(useCase, policy, publisher, telemetry),
        TOPIC,
        Duration.ofSeconds(30),
        clock);
  }

  private IdentityLinkedConsumer consumer() {
    return consumer(PASSTHROUGH, otel.telemetry);
  }

  private void add(long offset, byte[] value) {
    broker.addRecord(new ConsumerRecord<>(TOPIC, 0, offset, "key", value));
  }

  private static byte[] event(long version) {
    return IdentityEnvelopes.linked(UUID.randomUUID(), ACCOUNT, "CITIZEN", "PENDING", version);
  }

  @Test
  void commitsOnlyAfterTheUseCaseReturned() {
    add(0, event(1));
    add(1, event(2));

    consumer().pollOnce(Duration.ZERO);

    assertThat(journal).containsExactly("apply:1", "commit:1", "apply:2", "commit:2");
    assertThat(broker.committed(Set.of(PARTITION)).get(PARTITION).offset()).isEqualTo(2);
  }

  @Test
  void exhaustedRetriesGoToTheDeadLetterTopicThenCommit() {
    useCase =
        event -> {
          throw new ProfileStoreException("down", new RuntimeException());
        };
    add(0, event(1));

    consumer(retry(2), otel.telemetry).pollOnce(Duration.ZERO);

    assertThat(journal).containsExactly("dlq:RETRIES_EXHAUSTED", "commit:1");
  }

  private Policy retry(int maxAttempts) {
    return ResiliencePipeline.builder("citizen-identity-linked-test", Idempotency.IDEMPOTENT)
        .retry(
            new RetryConfig(
                maxAttempts,
                Duration.ZERO,
                1.0,
                Duration.ZERO,
                KafkaConsumerConfiguration::isTransient))
        .build();
  }

  @Test
  void transientFailuresAreRetriedThenSucceed() {
    useCase =
        event -> {
          if (++attempts < 3) {
            throw new ProfileStoreException("down", new RuntimeException());
          }
          journal.add("apply:" + event.aggregateVersion());
          return ApplyOutcome.APPLIED;
        };
    add(0, event(1));

    consumer(retry(3), otel.telemetry).pollOnce(Duration.ZERO);

    assertThat(attempts).isEqualTo(3);
    assertThat(journal).containsExactly("apply:1", "commit:1");
    assertThat(deadLetters).isEmpty();
  }

  @Test
  void permanentErrorsAreNotRetriedAndGoToTheDeadLetterTopicThenCommit() {
    useCase =
        event -> {
          attempts++;
          throw new EventIntegrityException();
        };
    UUID id = UUID.randomUUID();
    add(0, IdentityEnvelopes.linked(id, ACCOUNT, "CITIZEN", "PENDING", 1));

    consumer(retry(3), otel.telemetry).pollOnce(Duration.ZERO);

    assertThat(attempts).isEqualTo(1);
    assertThat(deadLetters)
        .singleElement()
        .satisfies(
            letter -> {
              assertThat(letter.errorCode()).isEqualTo("EVENT_INTEGRITY");
              assertThat(letter.eventId()).isEqualTo(id.toString());
              assertThat(letter.digest()).hasSize(64);
            });
    assertThat(journal).containsExactly("dlq:EVENT_INTEGRITY", "commit:1");
    assertThat(logs.output()).contains("\"level\":\"ERROR\"").contains("EVENT_INTEGRITY");
  }

  @Test
  void malformedRecordsAreQuarantinedWithoutPayload() {
    add(0, ("{\"cedula\":\"" + PII_LIKE + "\"").getBytes(StandardCharsets.UTF_8));

    consumer().pollOnce(Duration.ZERO);

    assertThat(deadLetters)
        .singleElement()
        .satisfies(
            letter -> {
              assertThat(letter.errorCode()).isEqualTo("EVENT_MALFORMED");
              assertThat(letter.toString()).doesNotContain(PII_LIKE);
            });
    assertThat(journal).containsExactly("dlq:EVENT_MALFORMED", "commit:1");
    assertThat(logs.output()).doesNotContain(PII_LIKE);
  }

  @Test
  void otherEventTypesAreCommittedWithoutApplying() {
    add(
        0,
        IdentityEnvelopes.json(
            UUID.randomUUID(), "AccountSuspended", ACCOUNT, "CITIZEN", "SUSPENDED", 2));

    consumer().pollOnce(Duration.ZERO);

    assertThat(journal).containsExactly("commit:1");
  }

  @Test
  void aVersionGapPausesThePartitionWarnsAndKeepsTheOffsetUncommitted() {
    useCase = event -> ApplyOutcome.VERSION_GAP;
    add(0, event(3));
    add(1, event(4));
    var consumer = consumer();

    consumer.pollOnce(Duration.ZERO);

    assertThat(journal).isEmpty();
    assertThat(broker.paused()).containsExactly(PARTITION);
    assertThat(broker.position(PARTITION)).isEqualTo(0);
    assertThat(logs.output()).contains("\"level\":\"WARN\"").contains("VERSION_GAP");

    // Still paused before the deadline, resumed after it.
    clock.advance(Duration.ofSeconds(29));
    consumer.pollOnce(Duration.ZERO);
    assertThat(broker.paused()).containsExactly(PARTITION);
    clock.advance(Duration.ofSeconds(2));
    consumer.pollOnce(Duration.ZERO);
    assertThat(broker.paused()).isEmpty();
  }

  @Test
  void anUnconfirmedDeadLetterPausesInsteadOfLosingTheRecord() {
    deadLetterDown = true;
    add(0, "garbage".getBytes(StandardCharsets.UTF_8));

    consumer().pollOnce(Duration.ZERO);

    assertThat(journal).isEmpty();
    assertThat(broker.paused()).containsExactly(PARTITION);
    assertThat(logs.output()).contains("DLQ_UNAVAILABLE");
  }

  @Test
  void anOpenCircuitPausesThePartition() {
    useCase =
        event -> {
          throw new ec.gob.sumak.resilience.CircuitOpenException("citizen-identity-linked-test");
        };
    add(0, event(1));

    consumer().pollOnce(Duration.ZERO);

    assertThat(journal).isEmpty();
    assertThat(broker.paused()).containsExactly(PARTITION);
  }

  @Test
  void correlationAndTraceContextComeFromTheHeaders() {
    var seen = new ArrayList<String>();
    useCase =
        event -> {
          seen.add(org.slf4j.MDC.get("correlation_id") + "/" + org.slf4j.MDC.get("trace_id"));
          return ApplyOutcome.APPLIED;
        };
    var record = new ConsumerRecord<>(TOPIC, 0, 0L, "key", event(1));
    record.headers().add("x-correlation-id", "corr-1234567890".getBytes(StandardCharsets.UTF_8));
    record
        .headers()
        .add(
            "traceparent",
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                .getBytes(StandardCharsets.UTF_8));
    broker.addRecord(record);

    consumer().pollOnce(Duration.ZERO);

    assertThat(seen).containsExactly("corr-1234567890/4bf92f3577b34da6a3ce929d0e0e4736");
    var span = otel.exporter.getFinishedSpanItems().getFirst();
    assertThat(span.getKind()).isEqualTo(SpanKind.CONSUMER);
    assertThat(span.getTraceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    assertThat(org.slf4j.MDC.get("correlation_id")).isNull();
  }

  @Test
  void logsNeverContainThePayloadOrTheAccountReference() {
    add(0, event(1));

    consumer().pollOnce(Duration.ZERO);

    assertThat(logs.output())
        .contains("\"level\":\"INFO\"")
        .doesNotContain(ACCOUNT.toString())
        .doesNotContain("accountRef");
    assertThat(new HashSet<>(journal)).isNotEmpty();
  }

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-12-06T10:00:00Z");

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
