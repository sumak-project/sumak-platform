package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.domain.MessageTemplate;
import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.RetryConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RequestNotificationServiceTest {
  private static final String SCOPE = "test-scope";
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC);
  private final InMemoryStores stores = new InMemoryStores();
  private final UUID recipient = UUID.randomUUID();
  private final UUID event = UUID.randomUUID();

  @BeforeEach
  void template() {
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(), "INCIDENT_STATUS", "es", 1, "Incidencia", "Estado {{status}}"));
  }

  private static Policy direct() {
    return new Policy() {
      @Override
      public <T> T execute(java.util.function.Supplier<T> operation) {
        return operation.get();
      }
    };
  }

  private RequestNotificationService service(Policy policy) {
    return new RequestNotificationService(stores, stores, stores, policy, CLOCK);
  }

  private RequestNotificationCommand command(UUID commandId, Map<String, String> variables) {
    return new RequestNotificationCommand(
        "INCIDENT_STATUS", recipient, event, commandId, variables);
  }

  @Test
  void createsOneInboxNotificationFromAnApprovedTemplate() {
    var outcome =
        service(direct()).request(SCOPE, command(UUID.randomUUID(), Map.of("status", "CLOSED")));

    assertThat(outcome.created()).isTrue();
    assertThat(outcome.status()).isEqualTo("CREATED");
    assertThat(stores.inbox).hasSize(1);
    assertThat(stores.inbox.get(outcome.notificationId()).variables())
        .containsEntry("status", "CLOSED");
  }

  @Test
  void sameCommandAndSameContentReturnsTheStoredResultWithoutASecondEffect() {
    var commandId = UUID.randomUUID();
    var first = service(direct()).request(SCOPE, command(commandId, Map.of("status", "CLOSED")));
    var replay = service(direct()).request(SCOPE, command(commandId, Map.of("status", "CLOSED")));

    assertThat(replay.notificationId()).isEqualTo(first.notificationId());
    assertThat(replay.status()).isEqualTo("DUPLICATE");
    assertThat(stores.inbox).hasSize(1);
  }

  @Test
  void sameCommandWithDifferentContentIsAConflict() {
    var commandId = UUID.randomUUID();
    service(direct()).request(SCOPE, command(commandId, Map.of("status", "CLOSED")));

    assertThatThrownBy(
            () -> service(direct()).request(SCOPE, command(commandId, Map.of("status", "OPEN"))))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(stores.inbox).hasSize(1);
  }

  @Test
  void anotherCommandForTheSameRecipientEventAndTemplateIsDeduplicatedByNaturalKey() {
    var first = service(direct()).request(SCOPE, command(UUID.randomUUID(), Map.of("status", "A")));
    var second =
        service(direct()).request(SCOPE, command(UUID.randomUUID(), Map.of("status", "A")));

    assertThat(second.notificationId()).isEqualTo(first.notificationId());
    assertThat(second.created()).isFalse();
    assertThat(stores.inbox).hasSize(1);
  }

  @Test
  void unknownTemplateAndUndeclaredVariablesAreRejectedWithoutEffect() {
    var other =
        new RequestNotificationCommand(
            "UNKNOWN_CODE", recipient, event, UUID.randomUUID(), Map.of());
    assertThatThrownBy(() -> service(direct()).request(SCOPE, other))
        .isInstanceOf(TemplateNotFoundException.class);
    assertThatThrownBy(
            () ->
                service(direct())
                    .request(SCOPE, command(UUID.randomUUID(), Map.of("phone", "0999999999"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(stores.inbox).isEmpty();
    assertThat(stores.idempotency).isEmpty();
  }

  @Test
  void commandRejectsFreeTextAndOversizedInput() {
    assertThatThrownBy(
            () ->
                new RequestNotificationCommand(
                    "not a code", recipient, event, UUID.randomUUID(), Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command(UUID.randomUUID(), Map.of("status", "x".repeat(121))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command(UUID.randomUUID(), Map.of("Bad-Name", "x")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command(UUID.randomUUID(), Map.of("status", "line\nbreak")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void retryRecoversATransientStoreFailureBecauseTheWriteIsIdempotent() {
    var policy =
        ResiliencePipeline.builder("request-test", Idempotency.IDEMPOTENT)
            .retry(
                new RetryConfig(
                    3,
                    Duration.ZERO,
                    1.0,
                    Duration.ZERO,
                    f -> f instanceof NotificationStoreException))
            .timeout(Duration.ofSeconds(2))
            .build();
    stores.failNext(2);

    var outcome =
        service(policy).request(SCOPE, command(UUID.randomUUID(), Map.of("status", "OK")));

    assertThat(outcome.created()).isTrue();
    assertThat(stores.inbox).hasSize(1);
  }

  @Test
  void persistentOutageBecomesUnavailableAndTheCircuitOpens() {
    var policy =
        ResiliencePipeline.builder("request-breaker-test", Idempotency.IDEMPOTENT)
            .circuitBreaker(
                new CircuitBreakerConfig(
                    2, Duration.ofMinutes(5), 1, f -> f instanceof NotificationStoreException))
            .timeout(Duration.ofSeconds(2))
            .build();
    stores.failNext(100);
    var service = service(policy);

    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> service.request(SCOPE, command(UUID.randomUUID(), Map.of())))
          .isInstanceOf(NotificationUnavailableException.class);
    }
    int before = stores.calls;
    assertThatThrownBy(() -> service.request(SCOPE, command(UUID.randomUUID(), Map.of())))
        .isInstanceOf(NotificationUnavailableException.class);
    assertThat(stores.calls).as("open circuit does not reach the store").isEqualTo(before);
  }

  @Test
  void digestIsStableAndSensitiveToEveryField() {
    var commandId = UUID.randomUUID();
    var base = RequestNotificationService.digest(command(commandId, Map.of("a", "1", "b", "2")));
    assertThat(base)
        .hasSize(64)
        .isEqualTo(
            RequestNotificationService.digest(command(commandId, Map.of("b", "2", "a", "1"))))
        .isNotEqualTo(
            RequestNotificationService.digest(command(commandId, Map.of("a", "1", "b", "3"))))
        .isNotEqualTo(
            RequestNotificationService.digest(command(commandId, Map.of("a", "12", "b", "2"))));
  }
}
