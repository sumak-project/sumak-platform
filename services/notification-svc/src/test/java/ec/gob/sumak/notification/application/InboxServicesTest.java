package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.domain.InboxNotification;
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
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InboxServicesTest {
  private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");
  private final InMemoryStores stores = new InMemoryStores();
  private final UUID recipient = UUID.randomUUID();
  private MessageTemplate template;

  @BeforeEach
  void template() {
    template =
        new MessageTemplate(
            UUID.randomUUID(), "INCIDENT_STATUS", "es", 1, "T", "Estado {{status}}");
    stores.template(template);
  }

  private static Policy direct() {
    return new Policy() {
      @Override
      public <T> T execute(java.util.function.Supplier<T> operation) {
        return operation.get();
      }
    };
  }

  private InboxQueryService queries(Policy policy) {
    return new InboxQueryService(stores, policy, Clock.fixed(T0, ZoneOffset.UTC));
  }

  private MarkReadService markRead() {
    return new MarkReadService(
        stores, stores, direct(), Clock.fixed(T0.plusSeconds(9), ZoneOffset.UTC));
  }

  private InboxNotification seed(UUID owner, int minute) {
    var n =
        InboxNotification.create(
            UUID.randomUUID(),
            owner,
            UUID.randomUUID(),
            template,
            Map.of("status", "S" + minute),
            T0.plusSeconds(60L * minute));
    stores.insert(n);
    return n;
  }

  @Test
  void pagesNewestFirstWithAnOpaqueKeysetCursor() {
    for (int i = 0; i < 5; i++) {
      seed(recipient, i);
    }
    seed(UUID.randomUUID(), 9); // another recipient never appears

    var first = queries(direct()).myNotifications(recipient, false, 2, "");
    assertThat(first.entries()).hasSize(2);
    assertThat(first.entries().get(0).notification().variables()).containsEntry("status", "S4");
    assertThat(first.nextCursor()).isNotEmpty();
    assertThat(first.unreadCount()).isEqualTo(5);

    var seen = new ArrayList<String>();
    var page = first;
    while (true) {
      page.entries().forEach(e -> seen.add(e.notification().variables().get("status")));
      if (page.nextCursor().isEmpty()) {
        break;
      }
      page = queries(direct()).myNotifications(recipient, false, 2, page.nextCursor());
    }
    assertThat(seen).containsExactly("S4", "S3", "S2", "S1", "S0");
  }

  @Test
  void unreadOnlyHidesReadItemsAndCountsDropAfterMarkRead() {
    var one = seed(recipient, 1);
    seed(recipient, 2);

    markRead().markRead(recipient, one.id());

    assertThat(queries(direct()).myNotifications(recipient, true, 0, "").entries()).hasSize(1);
    assertThat(queries(direct()).countUnread(recipient)).isEqualTo(1);
  }

  @Test
  void invalidPageSizeOrCursorIsAClientError() {
    assertThatThrownBy(() -> queries(direct()).myNotifications(recipient, false, 51, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> queries(direct()).myNotifications(recipient, false, 1, "%%%"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void markReadIsIdempotentAndKeepsTheFirstInstant() {
    var n = seed(recipient, 1);
    var first = markRead().markRead(recipient, n.id());
    var again =
        new MarkReadService(
                stores, stores, direct(), Clock.fixed(T0.plusSeconds(500), ZoneOffset.UTC))
            .markRead(recipient, n.id());

    assertThat(again).isEqualTo(first).isEqualTo(T0.plusSeconds(9));
  }

  @Test
  void anotherRecipientCannotReadOrLearnAboutTheNotification() {
    var n = seed(recipient, 1);
    assertThatThrownBy(() -> markRead().markRead(UUID.randomUUID(), n.id()))
        .isInstanceOf(NotificationNotFoundException.class);
    assertThatThrownBy(() -> markRead().markRead(recipient, UUID.randomUUID()))
        .isInstanceOf(NotificationNotFoundException.class);
    assertThat(stores.inbox.get(n.id()).isRead()).isFalse();
  }

  @Test
  void readRetriesATransientFailureAndOpensTheCircuitOnAnOutage() {
    var retrying =
        ResiliencePipeline.builder("read-retry-test", Idempotency.IDEMPOTENT)
            .retry(
                new RetryConfig(
                    3,
                    Duration.ZERO,
                    1.0,
                    Duration.ZERO,
                    f -> f instanceof NotificationStoreException))
            .timeout(Duration.ofSeconds(2))
            .build();
    seed(recipient, 1);
    stores.failNext(2);
    assertThat(queries(retrying).countUnread(recipient)).isEqualTo(1);

    var breaking =
        ResiliencePipeline.builder("read-breaker-test", Idempotency.IDEMPOTENT)
            .circuitBreaker(
                new CircuitBreakerConfig(
                    2, Duration.ofMinutes(5), 1, f -> f instanceof NotificationStoreException))
            .timeout(Duration.ofSeconds(2))
            .build();
    stores.failNext(100);
    var service = queries(breaking);
    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> service.countUnread(recipient))
          .isInstanceOf(NotificationUnavailableException.class);
    }
    int before = stores.calls;
    assertThatThrownBy(() -> service.countUnread(recipient))
        .isInstanceOf(NotificationUnavailableException.class);
    assertThat(stores.calls).isEqualTo(before);
  }
}
