package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.OutboxEvent;
import ec.gob.sumak.notification.application.port.OutboxWriter;
import ec.gob.sumak.notification.domain.MessageTemplate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The ADR-0011 envelope of the notification events and the services that append them. */
class NotificationEventRecorderTest {
  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID NOTIFICATION = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
  private static final UUID RECIPIENT = UUID.fromString("00000000-0000-4000-8000-0000000000b2");
  private static final UUID EVENT_ID = UUID.fromString("00000000-0000-4000-8000-0000000000c3");

  private final List<OutboxEvent> rows = new ArrayList<>();
  private boolean duplicate;
  private final OutboxWriter writer =
      event -> {
        rows.add(event);
        return !duplicate;
      };
  private final NotificationEventRecorder recorder =
      new NotificationEventRecorder(writer, CLOCK, "qa", () -> EVENT_ID);

  @Test
  void createdCarriesReferencesTypeAndVersionInTheEnvelope() throws Exception {
    recorder.created(NOTIFICATION, RECIPIENT, "ACCOUNT_SUSPENDED", 1);

    assertThat(rows).hasSize(1);
    var row = rows.getFirst();
    assertThat(row.eventType()).isEqualTo("NotificationCreated");
    assertThat(row.aggregateType()).isEqualTo("notification");
    assertThat(row.aggregateRef()).isEqualTo(NOTIFICATION);
    assertThat(row.aggregateVersion()).isEqualTo(1);
    JsonNode root = JSON.readTree(row.envelope());
    assertThat(root.get("eventId").asString()).isEqualTo(EVENT_ID.toString());
    assertThat(root.get("producer").asString()).isEqualTo("notification-svc");
    assertThat(root.get("audience").asString()).isEqualTo("restricted");
    assertThat(root.get("environment").asString()).isEqualTo("qa");
    assertThat(root.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(root.get("occurredAt").asString()).isEqualTo(NOW.toString());
    assertThat(root.get("aggregateVersion").asString()).isEqualTo("1");
    var payload = root.get("payload");
    assertThat(payload.propertyNames())
        .containsExactlyInAnyOrder("notificationRef", "recipientRef", "type", "version");
    assertThat(payload.get("recipientRef").asString()).isEqualTo(RECIPIENT.toString());
    assertThat(payload.get("type").asString()).isEqualTo("ACCOUNT_SUSPENDED");
  }

  @Test
  void readCarriesTheReadInstantAndTheNextVersion() throws Exception {
    recorder.read(NOTIFICATION, RECIPIENT, NOW, 2);

    var root = JSON.readTree(rows.getFirst().envelope());
    assertThat(rows.getFirst().eventType()).isEqualTo("NotificationRead");
    assertThat(root.get("payload").propertyNames())
        .containsExactlyInAnyOrder("notificationRef", "recipientRef", "readAt", "version");
    assertThat(root.get("payload").get("readAt").asString()).isEqualTo(NOW.toString());
    assertThat(root.get("payload").get("version").asString()).isEqualTo("2");
  }

  @Test
  void theCorrelationIdTravelsOnlyWhenItIsAUuid() throws Exception {
    MDC.put("correlation_id", "00000000-0000-4000-8000-0000000000d4");
    try {
      recorder.created(NOTIFICATION, RECIPIENT, "IDENTITY_LINKED", 1);
      MDC.put("correlation_id", "not a uuid");
      recorder.created(NOTIFICATION, RECIPIENT, "IDENTITY_LINKED", 2);
    } finally {
      MDC.remove("correlation_id");
    }
    assertThat(JSON.readTree(rows.get(0).envelope()).get("correlationId").asString())
        .isEqualTo("00000000-0000-4000-8000-0000000000d4");
    assertThat(JSON.readTree(rows.get(1).envelope()).has("correlationId")).isFalse();
  }

  @Test
  void anInvalidTypeOrVersionIsRejectedBeforeAnyRow() {
    assertThatThrownBy(() -> recorder.created(NOTIFICATION, RECIPIENT, "free text!", 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> recorder.created(NOTIFICATION, RECIPIENT, "IDENTITY_LINKED", 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(rows).isEmpty();
  }

  @Test
  void aRepeatedAppendIsReportedAsWarningNotAsFailure() {
    duplicate = true;
    try (var logs = new ec.gob.sumak.notification.logging.LogCapture()) {
      recorder.created(NOTIFICATION, RECIPIENT, "IDENTITY_LINKED", 1);
      assertThat(logs.output()).contains("OUTBOX_EVENT_ALREADY_RECORDED");
    }
  }

  @Test
  void aNewNotificationAndItsFirstReadEachAppendOneEvent() {
    var stores = new InMemoryStores();
    stores.template(
        new MessageTemplate(UUID.randomUUID(), "IDENTITY_LINKED", "es", 1, "T", "{{occurred_at}}"));
    var direct =
        new ec.gob.sumak.resilience.Policy() {
          @Override
          public <T> T execute(java.util.function.Supplier<T> operation) {
            return operation.get();
          }
        };
    var requests = new RequestNotificationService(stores, stores, stores, direct, CLOCK, recorder);
    var reads = new MarkReadService(stores, stores, direct, CLOCK, recorder);
    var command =
        new RequestNotificationCommand(
            "IDENTITY_LINKED",
            RECIPIENT,
            UUID.randomUUID(),
            UUID.randomUUID(),
            Map.of("occurred_at", NOW.toString()));

    var outcome = requests.request("scope", command);
    requests.request("scope", command);
    assertThat(rows).extracting(OutboxEvent::eventType).containsExactly("NotificationCreated");

    reads.markRead(RECIPIENT, outcome.notificationId());
    reads.markRead(RECIPIENT, outcome.notificationId());
    assertThat(rows)
        .extracting(OutboxEvent::eventType)
        .containsExactly("NotificationCreated", "NotificationRead");
    assertThat(rows.get(1).aggregateVersion()).isEqualTo(2);
    assertThat(rows.get(1).aggregateRef()).isEqualTo(outcome.notificationId());
  }
}
