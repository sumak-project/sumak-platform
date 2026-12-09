package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.FcmDeliveryStore;
import ec.gob.sumak.notification.application.port.FcmDispatcher;
import ec.gob.sumak.notification.application.port.FcmDispatcher.Attempt;
import ec.gob.sumak.notification.application.port.FcmDispatcher.Outcome;
import ec.gob.sumak.notification.domain.MessageTemplate;
import ec.gob.sumak.notification.logging.LogCapture;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FcmDeliveryServiceTest {
  private static final String FCM_TOKEN = "synthetic-fcm-token-AAAA1111:BBBB2222";
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryFcm fcm = new InMemoryFcm();
  private final List<FcmDispatcher.Message> sent = new ArrayList<>();
  private Attempt answer = new Attempt(Outcome.SENT, null);
  private RuntimeException failure;
  private FcmDeliveryService service;
  private final UUID user = UUID.randomUUID();
  private UUID device;

  @BeforeEach
  void setUp() {
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(), "LOGIN_SUCCEEDED", "es", 1, "Titulo", "Ingreso {{occurred_at}}"));
    device = fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    service =
        new FcmDeliveryService(
            fcm,
            fcm,
            stores,
            message -> {
              sent.add(message);
              if (failure != null) {
                throw failure;
              }
              return answer;
            },
            Clock.systemUTC());
  }

  private UUID queue() {
    var id = UUID.randomUUID();
    fcm.insertPending(
        new FcmDeliveryStore.Delivery(
            id,
            UUID.randomUUID(),
            user,
            device,
            "LOGIN_SUCCEEDED",
            Map.of("occurred_at", "2026-12-07T10:00:00Z"),
            0));
    return id;
  }

  @Test
  void sentRendersTheTemplateAndMarksSent() {
    var id = queue();
    service.deliver(id);
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.SENT);
    assertThat(sent).hasSize(1);
    assertThat(sent.get(0).token()).isEqualTo(FCM_TOKEN);
    assertThat(sent.get(0).title()).isEqualTo("Titulo");
    assertThat(sent.get(0).body()).isEqualTo("Ingreso 2026-12-07T10:00:00Z");
    service.deliver(id);
    assertThat(sent).hasSize(1);
  }

  @Test
  void invalidTokenDisablesTheDevice() {
    answer = new Attempt(Outcome.INVALID_TOKEN, "UNREGISTERED");
    var id = queue();
    service.deliver(id);
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.FAILED);
    assertThat(fcm.reasons.get(id)).isEqualTo("INVALID_TOKEN");
    assertThat(fcm.isActive(device)).isFalse();
  }

  @Test
  void notSentIsRetriedUntilTheAttemptsAreSpent() {
    answer = new Attempt(Outcome.RETRY_NOT_SENT, "HTTP_503");
    var id = queue();
    service.deliver(id);
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.PENDING);
    service.sweepPending(Duration.ZERO, 10);
    service.sweepPending(Duration.ZERO, 10);
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.FAILED);
    assertThat(fcm.reasons.get(id)).isEqualTo("RETRIES_EXHAUSTED");
    assertThat(sent).hasSize(3);
    assertThat(fcm.isActive(device)).isTrue();
  }

  @Test
  void unknownIsNeverResent() {
    answer = new Attempt(Outcome.UNKNOWN, "TIMEOUT");
    var id = queue();
    service.deliver(id);
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.UNKNOWN);
    service.sweepPending(Duration.ZERO, 10);
    service.deliver(id);
    assertThat(sent).hasSize(1);
  }

  @Test
  void aDispatcherExceptionIsUnknownAndNeverResent() {
    failure = new IllegalStateException("boom " + FCM_TOKEN);
    var id = queue();
    try (var logs = new LogCapture()) {
      service.deliver(id);
      assertThat(logs.output()).isNotBlank().doesNotContain(FCM_TOKEN);
    }
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.UNKNOWN);
    assertThat(fcm.reasons.get(id)).isEqualTo("DISPATCH_ERROR");
    service.sweepPending(Duration.ZERO, 10);
    assertThat(sent).hasSize(1);
  }

  @Test
  void aRevokedDeviceGetsNoDestinationAndNoSend() {
    var id = queue();
    fcm.revokeAll(user);
    service.deliver(id);
    assertThat(fcm.statuses.get(id)).isEqualTo(Status.FAILED);
    assertThat(fcm.reasons.get(id)).isEqualTo("NO_DESTINATION");
    assertThat(sent).isEmpty();
  }

  @Test
  void aMissingTemplateFailsWithoutSending() {
    stores.templates.clear();
    var id = queue();
    service.deliver(id);
    assertThat(fcm.reasons.get(id)).isEqualTo("TEMPLATE_NOT_FOUND");
    assertThat(sent).isEmpty();
  }

  @Test
  void theTokenNeverAppearsInLogs() {
    try (var logs = new LogCapture()) {
      service.deliver(queue());
      answer = new Attempt(Outcome.INVALID_TOKEN, "UNREGISTERED");
      service.deliver(queue());
      answer = new Attempt(Outcome.RETRY_NOT_SENT, "HTTP_503");
      service.deliver(queue());
      answer = new Attempt(Outcome.UNKNOWN, "TIMEOUT");
      service.deliver(queue());
      assertThat(logs.output())
          .isNotBlank()
          .doesNotContain(FCM_TOKEN)
          .doesNotContain("AAAA1111")
          .doesNotContain(user.toString());
    }
  }
}
