package ec.gob.sumak.notification.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.adapter.NotificationTelemetry;
import ec.gob.sumak.notification.adapter.in.kafka.DomainEventRecordProcessor.Decision;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DomainEventRecordProcessorTest {
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final List<DeadLetter> letters = new ArrayList<>();
  private boolean dlqDown;
  private DomainEventRecordProcessor processor;
  private final UUID account = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(), "IDENTITY_LINKED", "es", 1, "T", "Vinculada {{occurred_at}}"));
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(),
            "CONFIG_RULE_PUBLISHED",
            "es",
            1,
            "T",
            "{{rule_code}} {{rule_version}} {{effective_from}}"));
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(),
            "INCIDENT_STATUS_CHANGED",
            "es",
            2,
            "T",
            "{{occurred_at}} {{status}}"));
    Policy direct =
        new Policy() {
          @Override
          public <T> T execute(Supplier<T> operation) {
            return operation.get();
          }
        };
    var telegram =
        new TelegramDeliveryService(
            events,
            events,
            message -> {
              throw new IllegalStateException("no telegram in this test");
            },
            Clock.systemUTC());
    var service =
        new ProcessDomainEventService(
            stores,
            new EventNotificationMapper(),
            new RequestNotificationService(stores, stores, stores, direct, Clock.systemUTC()),
            events,
            events,
            events,
            events,
            telegram,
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
    processor = new DomainEventRecordProcessor(service, dlq, NotificationTelemetry.noop());
  }

  private static ConsumerRecord<String, byte[]> record(String topic, String json) {
    return new ConsumerRecord<>(topic, 0, 7, "k", json.getBytes(StandardCharsets.UTF_8));
  }

  private String identityLinked(UUID eventId) {
    return "{\"eventId\":\""
        + eventId
        + "\",\"eventType\":\"IdentityLinked\",\"schemaVersion\":1,\"producer\":\"identity-svc\","
        + "\"aggregateType\":\"identity\",\"aggregateRef\":\""
        + account
        + "\",\"aggregateVersion\":\"1\",\"occurredAt\":\"2026-12-07T10:00:00Z\","
        + "\"environment\":\"dev\",\"audience\":\"restricted\","
        + "\"payload\":{\"accountRef\":\""
        + account
        + "\",\"channel\":\"ADMIN_WEB\",\"status\":\"ACTIVE\",\"version\":\"1\"}}";
  }

  @Test
  void aValidEnvelopeCreatesTheNotificationAndCommits() {
    var id = UUID.randomUUID();
    assertThat(processor.process(record("dev.sumak.identity.restricted.v1", identityLinked(id))))
        .isEqualTo(Decision.COMMIT);
    assertThat(events.notificationsOf(account)).hasSize(1);
    // Redelivery: same event id, no second notification.
    assertThat(processor.process(record("dev.sumak.identity.restricted.v1", identityLinked(id))))
        .isEqualTo(Decision.COMMIT);
    assertThat(events.notificationsOf(account)).hasSize(1);
    assertThat(letters).isEmpty();
  }

  @Test
  void theFlatConfigPayloadIsRecognizedWithoutAnEventType() {
    var json =
        "{\"eventId\":\""
            + UUID.randomUUID()
            + "\",\"occurredAt\":\"2026-12-07T10:00:00Z\",\"aggregateId\":\""
            + UUID.randomUUID()
            + "\",\"aggregateVersion\":2,\"ruleId\":\""
            + UUID.randomUUID()
            + "\",\"ruleCode\":\"VOTING_WINDOW\",\"version\":2,"
            + "\"effectiveFrom\":\"2026-12-08T00:00:00Z\"}";
    events.known.add(account);
    assertThat(processor.process(record("sumak.config.configuration-rule-published.v1", json)))
        .isEqualTo(Decision.COMMIT);
    assertThat(events.notificationsOf(account)).hasSize(1);
    assertThat(events.notificationsOf(account).get(0).variables())
        .containsEntry("rule_code", "VOTING_WINDOW")
        .containsEntry("rule_version", "2");
  }

  @Test
  void anIncidentStatusChangeNotifiesTheRecipientOnce() {
    var incident = UUID.randomUUID();
    var json =
        "{\"eventId\":\""
            + UUID.randomUUID()
            + "\",\"occurredAt\":\"2026-12-19T12:00:00Z\",\"aggregateId\":\""
            + incident
            + "\",\"aggregateVersion\":2,\"incidentRef\":\""
            + incident
            + "\",\"recipientRef\":\""
            + account
            + "\",\"status\":\"REJECTED\",\"reasonCode\":\"OUTSIDE_TERRITORY\"}";
    for (int delivery = 0; delivery < 2; delivery++) {
      assertThat(processor.process(record("sumak.incident.incident-status-changed.v1", json)))
          .isEqualTo(Decision.COMMIT);
    }
    assertThat(events.notificationsOf(account)).hasSize(1);
    assertThat(events.notificationsOf(account).get(0).variables())
        .containsEntry("status", "REJECTED")
        .doesNotContainKey("reason_code");
    assertThat(events.notificationsOf(incident)).isEmpty();
    assertThat(letters).isEmpty();
  }

  @Test
  void malformedRecordsGoToTheDeadLetterTopicAndCommit() {
    for (String bad : new String[] {"not json", "[]", "{\"eventType\":\"IdentityLinked\"}"}) {
      assertThat(processor.process(record("t", bad))).isEqualTo(Decision.COMMIT);
    }
    assertThat(letters).hasSize(3);
    assertThat(letters).allSatisfy(l -> assertThat(l.errorCode()).isEqualTo("EVENT_MALFORMED"));
    assertThat(stores.inbox).isEmpty();
  }

  @Test
  void aPermanentlyRejectedEventIsQuarantined() {
    var json =
        identityLinked(UUID.randomUUID())
            .replace("\"occurredAt\":\"2026-12-07T10:00:00Z\"", "\"occurredAt\":\"x\"");
    assertThat(processor.process(record("t", json))).isEqualTo(Decision.COMMIT);
    assertThat(letters).hasSize(1);
    var withoutTemplate =
        identityLinked(UUID.randomUUID()).replace("IdentityLinked", "KeycloakLogin");
    // Parsed as an unmapped type here (no such template), so it is rejected permanently.
    assertThat(processor.process(record("t", withoutTemplate))).isEqualTo(Decision.COMMIT);
    assertThat(letters).hasSize(2);
    assertThat(letters.get(1).errorCode()).isEqualTo("EVENT_REJECTED");
  }

  @Test
  void anUnknownEventTypeIsSkippedAndCommitted() {
    var json = identityLinked(UUID.randomUUID()).replace("IdentityLinked", "SomethingNew");
    assertThat(processor.process(record("t", json))).isEqualTo(Decision.COMMIT);
    assertThat(letters).isEmpty();
    assertThat(stores.inbox).isEmpty();
  }

  @Test
  void anUnconfirmedDeadLetterPausesThePartition() {
    dlqDown = true;
    assertThat(processor.process(record("t", "not json"))).isEqualTo(Decision.PAUSE_PARTITION);
  }

  @Test
  void aStoreOutageNeverReachesTheDeadLetterTopic() {
    stores.failNext(1000);
    // The policy is direct here, so the store failure surfaces as an unexpected failure: paused.
    assertThat(processor.process(record("t", identityLinked(UUID.randomUUID()))))
        .isEqualTo(Decision.PAUSE_PARTITION);
    assertThat(letters).isEmpty();
  }

  @Test
  void aReusedEventIdWithOtherContentGoesToTheDeadLetterTopicAndCommits() {
    var id = UUID.fromString("00000000-0000-4000-8000-0000000000e4");
    assertThat(processor.process(record("t", identityLinked(id)))).isEqualTo(Decision.COMMIT);
    var tampered = identityLinked(id).replace("\"status\":\"ACTIVE\"", "\"status\":\"BLOCKED\"");

    try (var logs = new ec.gob.sumak.notification.logging.LogCapture()) {
      assertThat(processor.process(record("t", tampered))).isEqualTo(Decision.COMMIT);
      assertThat(logs.output()).contains("EVENT_DIGEST_MISMATCH").doesNotContain("BLOCKED");
    }

    assertThat(letters).hasSize(1);
    assertThat(letters.getFirst().errorCode()).isEqualTo("EVENT_DIGEST_MISMATCH");
    assertThat(letters.getFirst().eventId()).isEqualTo(id.toString());
    assertThat(events.notificationsOf(account)).hasSize(1);
  }

  @Test
  void aMismatchWhoseDeadLetterIsNotConfirmedKeepsTheOffset() {
    var id = UUID.fromString("00000000-0000-4000-8000-0000000000e5");
    processor.process(record("t", identityLinked(id)));
    dlqDown = true;
    var tampered = identityLinked(id).replace("\"status\":\"ACTIVE\"", "\"status\":\"BLOCKED\"");
    assertThat(processor.process(record("t", tampered))).isEqualTo(Decision.PAUSE_PARTITION);
  }
}
