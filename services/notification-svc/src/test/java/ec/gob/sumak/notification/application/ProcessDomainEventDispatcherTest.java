package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.application.port.DeliveryDispatcher;
import ec.gob.sumak.notification.application.port.DeliveryDispatcher.Channel;
import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.FcmDispatcher;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.domain.MessageTemplate;
import ec.gob.sumak.resilience.Policy;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** SCRUM-224: with a work queue the committed deliveries are published, never run inline. */
class ProcessDomainEventDispatcherTest {
  private static final String CHAT = "123456789";
  private static final String FCM_TOKEN = "synthetic-fcm-token-AAAA1111:BBBB2222";
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final InMemoryFcm fcm = new InMemoryFcm();
  private final UUID user = UUID.randomUUID();
  private final List<String> published = new ArrayList<>();
  private final List<Runnable> executorCalls = new ArrayList<>();
  private final List<Object> sends = new ArrayList<>();
  private RuntimeException publishFailure;
  private ProcessDomainEventService service;

  @BeforeEach
  void setUp() {
    stores.template(
        new MessageTemplate(
            UUID.randomUUID(),
            "ACCOUNT_SUSPENDED",
            "es",
            1,
            "Titulo",
            "Cuerpo {{occurred_at}} {{status}} {{rule_code}} {{rule_version}} {{effective_from}}"));
    Policy direct =
        new Policy() {
          @Override
          public <T> T execute(Supplier<T> operation) {
            return operation.get();
          }
        };
    DeliveryDispatcher dispatcher =
        (channel, id) -> {
          if (publishFailure != null) {
            throw publishFailure;
          }
          published.add(channel + ":" + id);
        };
    var telegram =
        new TelegramDeliveryService(
            events,
            events,
            m -> {
              sends.add(m);
              return new TelegramDispatcher.Attempt(TelegramDispatcher.Outcome.SENT, null);
            },
            Clock.systemUTC());
    var fcmDelivery =
        new FcmDeliveryService(
            fcm,
            fcm,
            stores,
            m -> {
              sends.add(m);
              return new FcmDispatcher.Attempt(FcmDispatcher.Outcome.SENT, null);
            },
            Clock.systemUTC());
    service =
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
            executorCalls::add,
            true,
            new ProcessDomainEventService.FcmChannel(fcm, fcm, fcmDelivery, executorCalls::add),
            dispatcher);
  }

  private DomainEvent suspended() {
    return new DomainEvent(
        UUID.randomUUID(),
        "AccountSuspended",
        Instant.parse("2026-12-07T10:00:00Z"),
        user,
        Map.of("accountRef", user.toString(), "status", "SUSPENDED"));
  }

  @Test
  void dispatcherReceivesTelegramAndFcmIdsAndExecutorsAreNotUsed() {
    events.chats.put(user, CHAT);
    fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    var outcome = service.process(suspended());
    assertThat(outcome).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    var telegramId = events.deliveries.keySet().iterator().next();
    var fcmId = fcm.deliveries.keySet().iterator().next();
    assertThat(published)
        .containsExactlyInAnyOrder(Channel.TELEGRAM + ":" + telegramId, Channel.FCM + ":" + fcmId);
    assertThat(executorCalls).isEmpty();
    assertThat(sends).isEmpty();
    assertThat(events.statuses.values()).containsExactly(Status.PENDING);
    assertThat(fcm.statuses.values()).containsExactly(Status.PENDING);
  }

  @Test
  void publishFailureDoesNotThrowLeavesRowsPendingAndSkipsExecutors() {
    events.chats.put(user, CHAT);
    fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    publishFailure = new IllegalStateException("broker down");
    var outcome = service.process(suspended());
    assertThat(outcome).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(published).isEmpty();
    assertThat(executorCalls).isEmpty();
    assertThat(sends).isEmpty();
    assertThat(events.deliveries).hasSize(1);
    assertThat(events.statuses.values()).containsExactly(Status.PENDING);
    assertThat(events.notificationsOf(user)).hasSize(1);
  }
}
