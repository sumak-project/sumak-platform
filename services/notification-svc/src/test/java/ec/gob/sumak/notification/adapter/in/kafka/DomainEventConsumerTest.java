package ec.gob.sumak.notification.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import ec.gob.sumak.notification.application.InMemoryEventStore;
import ec.gob.sumak.notification.application.InMemoryStores;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDeliveryService;
import ec.gob.sumak.notification.domain.MessageTemplate;
import ec.gob.sumak.resilience.Policy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;

/** Fake broker: the offset is committed only after the event was applied or quarantined. */
class DomainEventConsumerTest {
  private static final TopicPartition PARTITION = new TopicPartition("t", 0);
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final List<DeadLetter> letters = new ArrayList<>();
  private final List<Long> commits = new ArrayList<>();
  private boolean dlqDown;

  private MockConsumer<String, byte[]> broker() {
    var mock =
        new MockConsumer<String, byte[]>("earliest") {
          @Override
          public synchronized void commitSync(Map<TopicPartition, OffsetAndMetadata> offsets) {
            super.commitSync(offsets);
            commits.add(offsets.get(PARTITION).offset());
          }
        };
    mock.assign(List.of(PARTITION));
    mock.updateBeginningOffsets(Map.of(PARTITION, 0L));
    return mock;
  }

  private DomainEventConsumer consumer(MockConsumer<String, byte[]> broker) {
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(), "IDENTITY_LINKED", "es", 1, "T", "Vinculada {{occurred_at}}"));
    Policy direct =
        new Policy() {
          @Override
          public <T> T execute(Supplier<T> operation) {
            return operation.get();
          }
        };
    var service =
        new ProcessDomainEventService(
            stores,
            new EventNotificationMapper(),
            new RequestNotificationService(stores, stores, stores, direct, Clock.systemUTC()),
            events,
            events,
            events,
            events,
            new TelegramDeliveryService(events, events, m -> null, Clock.systemUTC()),
            direct,
            Runnable::run,
            false);
    DeadLetterPublisher dlq =
        letter -> {
          if (dlqDown) {
            throw new DeadLetterPublisher.DeadLetterException(new RuntimeException());
          }
          letters.add(letter);
        };
    return new DomainEventConsumer(
        broker,
        new DomainEventRecordProcessor(service, dlq, NotificationTelemetry.noop()),
        List.of("t"),
        Duration.ofSeconds(30),
        Clock.systemUTC());
  }

  private static ConsumerRecord<String, byte[]> record(long offset, String json) {
    return new ConsumerRecord<>("t", 0, offset, "k", json.getBytes(StandardCharsets.UTF_8));
  }

  private static String identityLinked() {
    var account = UUID.randomUUID();
    return "{\"eventId\":\""
        + UUID.randomUUID()
        + "\",\"eventType\":\"IdentityLinked\",\"aggregateRef\":\""
        + account
        + "\",\"occurredAt\":\"2026-12-07T10:00:00Z\",\"payload\":{\"accountRef\":\""
        + account
        + "\"}}";
  }

  @Test
  void validAndMalformedRecordsAreCommittedInOrder() {
    var broker = broker();
    var consumer = consumer(broker);
    broker.addRecord(record(0, identityLinked()));
    broker.addRecord(record(1, "garbage"));
    broker.addRecord(record(2, identityLinked()));
    consumer.pollOnce(Duration.ofMillis(10));
    assertThat(commits).containsExactly(1L, 2L, 3L);
    assertThat(letters).hasSize(1);
    assertThat(stores.inbox).hasSize(2);
  }

  @Test
  void anUnconfirmedDeadLetterKeepsTheOffsetUncommitted() {
    dlqDown = true;
    var broker = broker();
    var consumer = consumer(broker);
    broker.addRecord(record(0, "garbage"));
    broker.addRecord(record(1, identityLinked()));
    consumer.pollOnce(Duration.ofMillis(10));
    assertThat(commits).isEmpty();
    assertThat(stores.inbox).isEmpty();
    assertThat(broker.paused()).contains(PARTITION);
  }
}
