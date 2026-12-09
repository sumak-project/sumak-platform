package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.logging.LogCapture;
import ec.gob.sumak.resilience.Policy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class TelegramLinkServiceTest {
  private static final String CHAT = "987654321";
  private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final InMemoryLinkTokens tokens = new InMemoryLinkTokens();
  private final List<TelegramDispatcher.Message> sent = new ArrayList<>();
  private final Policy direct =
      new Policy() {
        @Override
        public <T> T execute(Supplier<T> operation) {
          return operation.get();
        }
      };
  private Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final UUID recipient = UUID.randomUUID();

  private TelegramLinkService service(String bot) {
    return new TelegramLinkService(
        stores,
        tokens,
        events,
        message -> {
          sent.add(message);
          return new TelegramDispatcher.Attempt(TelegramDispatcher.Outcome.SENT, null);
        },
        Runnable::run,
        direct,
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return clock.instant();
          }
        },
        bot);
  }

  private static String tokenOf(TelegramLinkService.Link link) {
    return link.deepLink().substring(link.deepLink().indexOf("start=") + 6);
  }

  @Test
  void createsADeepLinkWithARandomUrlSafeTokenStoredOnlyAsHash() {
    var service = service("SumakLocalBot");
    var link = service.create(recipient, "Ana", null, UUID.randomUUID());
    var token = tokenOf(link);
    assertThat(link.deepLink()).startsWith("https://t.me/SumakLocalBot?start=");
    assertThat(token).matches("[A-Za-z0-9_-]{43}");
    assertThat(link.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
    assertThat(tokens.rows).hasSize(1).doesNotContainKey(token);
    assertThat(tokens.rows.keySet().iterator().next())
        .isEqualTo(TelegramDestinationService.sha256(token));
    assertThat(tokenOf(service.create(UUID.randomUUID(), "Ana", null, UUID.randomUUID())))
        .isNotEqualTo(token);
  }

  @Test
  void aNewLinkSupersedesTheUnusedOneOfTheSameRecipient() {
    var service = service("SumakLocalBot");
    var first = tokenOf(service.create(recipient, "Ana", null, UUID.randomUUID()));
    var second = tokenOf(service.create(recipient, "Ana", null, UUID.randomUUID()));
    assertThat(service.complete(first, CHAT)).isEqualTo(TelegramLinkService.Result.INVALID);
    assertThat(service.complete(second, CHAT)).isEqualTo(TelegramLinkService.Result.LINKED);
  }

  @Test
  void completingLinksTheChatSendsTheWelcomeAndIsSingleUse() {
    var service = service("SumakLocalBot");
    var token = tokenOf(service.create(recipient, "Ana María", "+593999000111", UUID.randomUUID()));
    assertThat(service.complete(token, CHAT)).isEqualTo(TelegramLinkService.Result.LINKED);
    assertThat(events.activeChatId(recipient)).contains(CHAT);
    assertThat(sent).hasSize(1);
    assertThat(sent.get(0).templateCode()).isEqualTo("TELEGRAM_WELCOME");
    assertThat(sent.get(0).variables()).containsEntry("name", "Ana María");
    assertThat(sent.get(0).chatId()).isEqualTo(CHAT);
    // Another chat cannot reuse it, and nothing changes for the linked chat.
    assertThat(service.complete(token, "555555555")).isEqualTo(TelegramLinkService.Result.INVALID);
    assertThat(events.activeChatId(recipient)).contains(CHAT);
  }

  @Test
  void aRetryFromTheSameChatIsIdempotentAndReusesTheDeliveryId() {
    var service = service("SumakLocalBot");
    var token = tokenOf(service.create(recipient, "Ana", null, UUID.randomUUID()));
    assertThat(service.complete(token, CHAT)).isEqualTo(TelegramLinkService.Result.LINKED);
    assertThat(service.complete(token, CHAT)).isEqualTo(TelegramLinkService.Result.ALREADY_LINKED);
    assertThat(sent).hasSize(2);
    assertThat(sent.get(1).deliveryId()).isEqualTo(sent.get(0).deliveryId());
    assertThat(events.chats).hasSize(1);
  }

  @Test
  void anExpiredTokenIsInvalid() {
    var service = service("SumakLocalBot");
    var token = tokenOf(service.create(recipient, "Ana", null, UUID.randomUUID()));
    clock = Clock.fixed(NOW.plus(Duration.ofMinutes(15)), ZoneOffset.UTC);
    assertThat(service.complete(token, CHAT)).isEqualTo(TelegramLinkService.Result.INVALID);
    assertThat(events.chats).isEmpty();
    assertThat(sent).isEmpty();
  }

  @Test
  void unknownOrMalformedInputIsInvalidWithoutEchoingIt() {
    var service = service("SumakLocalBot");
    try (var logs = new LogCapture()) {
      assertThat(service.complete("A".repeat(43), CHAT))
          .isEqualTo(TelegramLinkService.Result.INVALID);
      assertThat(service.complete("short", CHAT)).isEqualTo(TelegramLinkService.Result.INVALID);
      assertThat(service.complete("A".repeat(43), "not-a-chat"))
          .isEqualTo(TelegramLinkService.Result.INVALID);
      assertThat(logs.output()).doesNotContain("A".repeat(43)).doesNotContain("not-a-chat");
    }
  }

  @Test
  void expiredAndUsedRowsArePurgedWhenANewLinkIsCreated() {
    var service = service("SumakLocalBot");
    service.create(UUID.randomUUID(), "Ana", null, UUID.randomUUID());
    clock = Clock.fixed(NOW.plus(Duration.ofHours(3)), ZoneOffset.UTC);
    service.create(recipient, "Ana", null, UUID.randomUUID());
    assertThat(tokens.rows).hasSize(1);
  }

  @Test
  void rejectsInvalidRequestsAndAMissingBot() {
    var service = service("SumakLocalBot");
    assertThatThrownBy(() -> service.create(recipient, "<b>x</b>", null, UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.create(recipient, "Ana", "0999", UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.create(recipient, "Ana", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service("").create(recipient, "Ana", null, UUID.randomUUID()))
        .isInstanceOf(NotificationUnavailableException.class);
    assertThatThrownBy(() -> service("bad bot!")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void neitherTokenChatNorNameIsLogged() {
    var service = service("SumakLocalBot");
    try (var logs = new LogCapture()) {
      var link = service.create(recipient, "Ana Secreta", null, UUID.randomUUID());
      var token = tokenOf(link);
      service.complete(token, CHAT);
      assertThat(logs.output())
          .doesNotContain(token)
          .doesNotContain(CHAT)
          .doesNotContain("Ana Secreta")
          .doesNotContain(recipient.toString());
    }
  }

  @Test
  void statusIsNotLinkedPendingThenLinkedAndPendingExpires() {
    var service = service("SumakLocalBot");
    assertThat(service.status(recipient)).isEqualTo(TelegramLinkService.Status.NOT_LINKED);
    var token = tokenOf(service.create(recipient, "Ana", null, UUID.randomUUID()));
    assertThat(service.status(recipient)).isEqualTo(TelegramLinkService.Status.PENDING);
    assertThat(service.status(UUID.randomUUID())).isEqualTo(TelegramLinkService.Status.NOT_LINKED);
    clock = Clock.fixed(NOW.plus(Duration.ofMinutes(15)), ZoneOffset.UTC);
    assertThat(service.status(recipient)).isEqualTo(TelegramLinkService.Status.NOT_LINKED);
    clock = Clock.fixed(NOW, ZoneOffset.UTC);
    service.complete(token, CHAT);
    assertThat(service.status(recipient)).isEqualTo(TelegramLinkService.Status.LINKED);
  }

  @Test
  void statusRejectsAMissingRecipient() {
    assertThatThrownBy(() -> service("SumakLocalBot").status(null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
