package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.application.port.TelegramDispatcher.Attempt;
import ec.gob.sumak.notification.application.port.TelegramDispatcher.Outcome;
import ec.gob.sumak.notification.domain.MessageTemplate;
import ec.gob.sumak.notification.logging.LogCapture;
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

class ProcessDomainEventServiceTest {
  private static final String CHAT = "123456789";
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final List<TelegramDispatcher.Message> sent = new ArrayList<>();
  private Attempt answer = new Attempt(Outcome.SENT, null);
  private RuntimeException dispatcherFailure;
  private ProcessDomainEventService service;
  private TelegramDeliveryService telegram;
  private final UUID user = UUID.randomUUID();
  private final InMemoryFcm fcm = new InMemoryFcm();
  private final List<ec.gob.sumak.notification.application.port.FcmDispatcher.Message> pushed =
      new ArrayList<>();
  private static final String FCM_TOKEN = "synthetic-fcm-token-AAAA1111:BBBB2222";

  @BeforeEach
  void setUp() {
    for (String code :
        List.of(
            "ACCOUNT_SUSPENDED",
            "IDENTITY_LINKED",
            "CONFIG_RULE_PUBLISHED",
            "LOGOUT_SUCCEEDED",
            "SESSION_REPLACED")) {
      stores.template(
          new MessageTemplate(
              UUID.randomUUID(),
              code,
              "es",
              1,
              "Titulo",
              "Cuerpo {{occurred_at}} {{status}} {{rule_code}} {{rule_version}} {{effective_from}}"));
    }
    Policy direct =
        new Policy() {
          @Override
          public <T> T execute(Supplier<T> operation) {
            return operation.get();
          }
        };
    TelegramDispatcher dispatcher =
        message -> {
          sent.add(message);
          if (dispatcherFailure != null) {
            throw dispatcherFailure;
          }
          return answer;
        };
    telegram = new TelegramDeliveryService(events, events, dispatcher, Clock.systemUTC());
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
            Runnable::run,
            true,
            new ProcessDomainEventService.FcmChannel(
                fcm,
                fcm,
                new FcmDeliveryService(
                    fcm,
                    fcm,
                    stores,
                    message -> {
                      pushed.add(message);
                      return new ec.gob.sumak.notification.application.port.FcmDispatcher.Attempt(
                          ec.gob.sumak.notification.application.port.FcmDispatcher.Outcome.SENT,
                          null);
                    },
                    Clock.systemUTC()),
                Runnable::run));
  }

  private DomainEvent suspended(UUID eventId) {
    return new DomainEvent(
        eventId,
        "AccountSuspended",
        Instant.parse("2026-12-07T10:00:00Z"),
        user,
        Map.of("accountRef", user.toString(), "status", "SUSPENDED"));
  }

  @Test
  void theSameEventTwiceCreatesOneNotificationAndOneDelivery() {
    events.chats.put(user, CHAT);
    var id = UUID.randomUUID();
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);
    assertThat(events.notificationsOf(user)).hasSize(1);
    assertThat(events.deliveries).hasSize(1);
    assertThat(sent).hasSize(1);
    assertThat(events.statuses.values()).containsExactly(Status.SENT);
  }

  @Test
  void aRecipientWithoutDestinationGetsOnlyTheInboxNotification() {
    service.process(suspended(UUID.randomUUID()));
    assertThat(events.notificationsOf(user)).hasSize(1);
    assertThat(events.deliveries).isEmpty();
    assertThat(sent).isEmpty();
  }

  @Test
  void telegramFailureNeverFailsTheInAppNotification() {
    events.chats.put(user, CHAT);
    dispatcherFailure = new IllegalStateException("boom " + CHAT);
    try (var logs = new LogCapture()) {
      var outcome = service.process(suspended(UUID.randomUUID()));
      assertThat(outcome).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
      assertThat(logs.output()).doesNotContain(CHAT).doesNotContain(user.toString());
    }
    assertThat(events.notificationsOf(user)).hasSize(1);
    // The send may have left: UNKNOWN, never resent.
    assertThat(events.statuses.values()).containsExactly(Status.UNKNOWN);
    int before = sent.size();
    telegram.sweepPending(java.time.Duration.ZERO, 10);
    assertThat(sent).hasSize(before);
  }

  @Test
  void receiverAnswersDriveTheStateMachine() {
    events.chats.put(user, CHAT);
    answer = new Attempt(Outcome.FAILED, "HTTP_400");
    service.process(suspended(UUID.randomUUID()));
    assertThat(events.statuses.values()).containsExactly(Status.FAILED);
    assertThat(events.reasons.values()).containsExactly("HTTP_400");
  }

  @Test
  void aCertainlyNotSentAnswerIsRetriedUntilTheAttemptsAreSpent() {
    events.chats.put(user, CHAT);
    answer = new Attempt(Outcome.RETRY_NOT_SENT, "HTTP_429");
    service.process(suspended(UUID.randomUUID()));
    assertThat(events.statuses.values()).containsExactly(Status.PENDING);
    telegram.sweepPending(java.time.Duration.ZERO, 10);
    telegram.sweepPending(java.time.Duration.ZERO, 10);
    telegram.sweepPending(java.time.Duration.ZERO, 10);
    assertThat(events.statuses.values()).containsExactly(Status.FAILED);
    assertThat(events.reasons.values()).containsExactly("RETRIES_EXHAUSTED");
    assertThat(sent).hasSize(3);
  }

  @Test
  void uncertainAnswersBecomeUnknown() {
    events.chats.put(user, CHAT);
    answer = new Attempt(Outcome.RETRY_UNCERTAIN, "TIMEOUT");
    service.process(suspended(UUID.randomUUID()));
    assertThat(events.statuses.values()).containsExactly(Status.UNKNOWN);
  }

  @Test
  void theMessageCarriesOnlySnakeCaseVariablesAndTheDeliveryId() {
    events.chats.put(user, CHAT);
    service.process(suspended(UUID.randomUUID()));
    var message = sent.get(0);
    assertThat(message.chatId()).isEqualTo(CHAT);
    assertThat(message.templateCode()).isEqualTo("ACCOUNT_SUSPENDED");
    assertThat(message.variables()).containsOnlyKeys("occurred_at", "status");
  }

  @Test
  void configurationRuleIsDeliveredToEveryKnownRecipientUpToTheCap() {
    var other = UUID.randomUUID();
    events.known.add(other);
    events.chats.put(user, CHAT);
    var event =
        new DomainEvent(
            UUID.randomUUID(),
            "ConfigurationRulePublished",
            Instant.parse("2026-12-07T10:00:00Z"),
            UUID.randomUUID(),
            Map.of("ruleCode", "R1", "version", "2", "effectiveFrom", "2026-12-08T00:00:00Z"));
    service.process(event);
    assertThat(events.notificationsOf(other)).hasSize(1);
    assertThat(events.notificationsOf(user)).hasSize(1);
    assertThat(events.deliveries).hasSize(1);

    for (int i = 0; i < ProcessDomainEventService.BROADCAST_LIMIT + 20; i++) {
      events.known.add(UUID.randomUUID());
    }
    var second =
        new DomainEvent(
            UUID.randomUUID(),
            "ConfigurationRulePublished",
            event.occurredAt(),
            UUID.randomUUID(),
            event.payload());
    service.process(second);
    long created =
        stores.inbox.values().stream().filter(n -> n.eventRef().equals(second.eventId())).count();
    assertThat(created).isEqualTo(ProcessDomainEventService.BROADCAST_LIMIT);
  }

  @Test
  void unknownEventTypeIsIgnoredWithAWarning() {
    try (var logs = new LogCapture()) {
      var outcome =
          service.process(
              new DomainEvent(
                  UUID.randomUUID(), "Whatever", Instant.now(), UUID.randomUUID(), Map.of()));
      assertThat(outcome).isEqualTo(ProcessDomainEventService.Outcome.IGNORED);
      assertThat(logs.output()).contains("\"level\":\"WARN\"");
    }
    assertThat(stores.inbox).isEmpty();
    assertThat(events.events).isEmpty();
  }

  @Test
  void aMissingTemplateIsAPermanentErrorAndNothingIsRecorded() {
    var event = new DomainEvent(UUID.randomUUID(), "KeycloakLogin", Instant.now(), user, Map.of());
    assertThatThrownBy(() -> service.process(event)).isInstanceOf(TemplateNotFoundException.class);
  }

  @Test
  void oneFcmDeliveryPerActiveDevice() {
    fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    fcm.addDevice(user, "device-key-2", FCM_TOKEN + "2");
    service.process(suspended(UUID.randomUUID()));
    assertThat(fcm.deliveries).hasSize(2);
    assertThat(fcm.deliveries.values()).extracting(d -> d.destinationRef()).doesNotHaveDuplicates();
    assertThat(fcm.statuses.values()).containsOnly(Status.SENT);
    assertThat(pushed).hasSize(2);
  }

  @Test
  void noDevicesMeansNoFcmDeliveries() {
    service.process(suspended(UUID.randomUUID()));
    assertThat(fcm.deliveries).isEmpty();
    assertThat(pushed).isEmpty();
    assertThat(events.notificationsOf(user)).hasSize(1);
  }

  @Test
  void aRedeliveredEventHasNoSecondFcmEffect() {
    fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    var id = UUID.randomUUID();
    service.process(suspended(id));
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);
    assertThat(fcm.deliveries).hasSize(1);
    assertThat(pushed).hasSize(1);
  }

  @Test
  void logoutRevokesTheDevicesAndPushesNothing() {
    var first = fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    var second = fcm.addDevice(user, "device-key-2", FCM_TOKEN + "2");
    var logout =
        new DomainEvent(UUID.randomUUID(), "KeycloakLogout", Instant.now(), user, Map.of());
    assertThat(service.process(logout)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(fcm.isActive(first)).isFalse();
    assertThat(fcm.isActive(second)).isFalse();
    assertThat(fcm.deliveries).isEmpty();
    assertThat(pushed).isEmpty();
    assertThat(events.notificationsOf(user)).hasSize(1);
  }

  @Test
  void aReplacedSessionNotifiesWithoutRevokingTheDevices() {
    var device = fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    var replaced =
        new DomainEvent(
            UUID.randomUUID(), "KeycloakSessionReplaced", Instant.now(), user, Map.of());
    assertThat(service.process(replaced)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(fcm.isActive(device)).isTrue();
    assertThat(pushed).hasSize(1);
    assertThat(events.notificationsOf(user)).hasSize(1);
  }

  @Test
  void theFcmTokenNeverReachesTheLogs() {
    fcm.addDevice(user, "device-key-1", FCM_TOKEN);
    try (var logs = new LogCapture()) {
      service.process(suspended(UUID.randomUUID()));
      assertThat(logs.output()).isNotBlank().doesNotContain(FCM_TOKEN).doesNotContain("AAAA1111");
    }
  }

  @Test
  void theSameEventIdWithTheSameContentIsANoOp() {
    var id = UUID.fromString("00000000-0000-4000-8000-0000000000e1");
    service.process(suspended(id));
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);
    assertThat(events.digests.get(id)).isEqualTo(suspended(id).digest()).hasSize(64);
  }

  @Test
  void theSameEventIdWithOtherContentIsRejectedWithoutEffectAndWithoutLoggingContent() {
    var id = UUID.fromString("00000000-0000-4000-8000-0000000000e2");
    events.chats.put(user, CHAT);
    service.process(suspended(id));
    int notifications = events.notificationsOf(user).size();
    int deliveries = events.deliveries.size();
    var tampered =
        new DomainEvent(
            id,
            "AccountSuspended",
            Instant.parse("2026-12-07T10:00:00Z"),
            user,
            Map.of("accountRef", user.toString(), "status", "TAMPERED-STATUS"));

    try (var logs = new LogCapture()) {
      assertThatThrownBy(() -> service.process(tampered))
          .isInstanceOf(EventDigestMismatchException.class);
      assertThat(logs.output())
          .contains("EVENT_DIGEST_MISMATCH")
          .contains("\"level\":\"WARN\"")
          .contains(id.toString())
          .doesNotContain("TAMPERED-STATUS");
    }

    assertThat(events.notificationsOf(user)).hasSize(notifications);
    assertThat(events.deliveries).hasSize(deliveries);
    assertThat(events.digests.get(id)).isEqualTo(suspended(id).digest());
  }

  @Test
  void aRowRecordedBeforeDigestsExistedIsOnlyADuplicate() {
    var id = UUID.fromString("00000000-0000-4000-8000-0000000000e3");
    events.events.add(id);
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);
  }

  @Test
  void aSuspensionCancelsUnsentExternalDeliveriesAndKeepsTheInAppRows() {
    var service = withCanceller();
    var earlier = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
    var inFlight = UUID.fromString("00000000-0000-4000-8000-0000000000f2");
    var sentAlready = UUID.fromString("00000000-0000-4000-8000-0000000000f3");
    var otherUser = UUID.fromString("00000000-0000-4000-8000-0000000000f4");
    for (var id : List.of(earlier, inFlight, sentAlready)) {
      events.insertPending(
          new ec.gob.sumak.notification.application.port.DeliveryStore.Delivery(
              id, UUID.randomUUID(), user, "IDENTITY_LINKED", Map.of(), 0));
    }
    events.insertPending(
        new ec.gob.sumak.notification.application.port.DeliveryStore.Delivery(
            otherUser, UUID.randomUUID(), UUID.randomUUID(), "IDENTITY_LINKED", Map.of(), 0));
    events.claim(inFlight);
    events.finish(sentAlready, Status.SENT, null);
    // An in-app notification of an earlier event stays.
    stores.inbox.put(
        UUID.randomUUID(),
        ec.gob.sumak.notification.domain.InboxNotification.create(
            UUID.randomUUID(),
            user,
            UUID.randomUUID(),
            new MessageTemplate(UUID.randomUUID(), "IDENTITY_LINKED", "es", 1, "T", "B"),
            Map.of(),
            Instant.parse("2026-12-07T09:00:00Z")));

    var id = UUID.fromString("00000000-0000-4000-8000-0000000000f5");
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(service.process(suspended(id)))
        .isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);

    assertThat(events.statuses.get(earlier)).isEqualTo(Status.CANCELLED);
    assertThat(events.reasons.get(earlier)).isEqualTo("ACCOUNT_SUSPENDED");
    assertThat(events.statuses.get(inFlight)).isEqualTo(Status.UNKNOWN);
    assertThat(events.statuses.get(sentAlready)).isEqualTo(Status.SENT);
    assertThat(events.statuses.get(otherUser)).isEqualTo(Status.PENDING);
    assertThat(events.notificationsOf(user)).hasSize(2);
  }

  @Test
  void otherEventTypesCancelNothing() {
    var service = withCanceller();
    var pending = UUID.fromString("00000000-0000-4000-8000-0000000000f6");
    events.insertPending(
        new ec.gob.sumak.notification.application.port.DeliveryStore.Delivery(
            pending, UUID.randomUUID(), user, "IDENTITY_LINKED", Map.of(), 0));
    var linked =
        new DomainEvent(
            UUID.randomUUID(),
            "IdentityLinked",
            Instant.now(),
            user,
            Map.of("accountRef", user.toString()));
    service.process(linked);
    assertThat(events.statuses.get(pending)).isEqualTo(Status.PENDING);
  }

  private ProcessDomainEventService withCanceller() {
    Policy direct =
        new Policy() {
          @Override
          public <T> T execute(Supplier<T> operation) {
            return operation.get();
          }
        };
    return new ProcessDomainEventService(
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
        false,
        null,
        null,
        events);
  }
}
