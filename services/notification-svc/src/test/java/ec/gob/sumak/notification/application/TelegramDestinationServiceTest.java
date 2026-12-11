package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.logging.LogCapture;
import ec.gob.sumak.resilience.Policy;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class TelegramDestinationServiceTest {
  private static final String PHONE = "+593999000111";
  private static final String CHAT = "987654321";
  private final InMemoryStores stores = new InMemoryStores();
  private final InMemoryEventStore events = new InMemoryEventStore(stores);
  private final Policy direct =
      new Policy() {
        @Override
        public <T> T execute(Supplier<T> operation) {
          return operation.get();
        }
      };
  private final TelegramDestinationService service =
      new TelegramDestinationService(stores, events, stores, direct);
  private final UUID recipient = UUID.randomUUID();

  @Test
  void linkIsIdempotentByCommandId() {
    var command = UUID.randomUUID();
    assertThat(service.link("s", recipient, PHONE, CHAT, command)).isEqualTo("LINKED");
    assertThat(service.link("s", recipient, PHONE, CHAT, command)).isEqualTo("UNCHANGED");
    assertThat(events.activeChatId(recipient)).contains(CHAT);
    assertThat(service.link("s", recipient, PHONE, CHAT, UUID.randomUUID())).isEqualTo("UNCHANGED");
  }

  @Test
  void reusingACommandWithOtherContentConflicts() {
    var command = UUID.randomUUID();
    service.link("s", recipient, PHONE, CHAT, command);
    assertThatThrownBy(() -> service.link("s", recipient, PHONE, "555", command))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void invalidInputIsRejectedWithoutEchoingIt() {
    try (var logs = new LogCapture()) {
      // Fixed command ids: a random UUID is hex and could contain the probe strings by chance.
      var first = UUID.fromString("11111111-1111-4111-8111-111111111111");
      var second = UUID.fromString("22222222-2222-4222-8222-222222222222");
      assertThatThrownBy(() -> service.link("s", recipient, "0999", CHAT, first))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> service.link("s", recipient, PHONE, "qzx", second))
          .isInstanceOf(IllegalArgumentException.class);
      assertThat(logs.output()).doesNotContain("0999").doesNotContain("qzx");
    }
  }

  @Test
  void unlinkDeactivatesAndIsIdempotent() {
    service.link("s", recipient, PHONE, CHAT, UUID.randomUUID());
    assertThat(service.unlink(recipient)).isEqualTo("UNLINKED");
    assertThat(service.unlink(recipient)).isEqualTo("NOT_LINKED");
    assertThat(events.hasActive(recipient)).isFalse();
  }

  @Test
  void neitherPhoneNorChatIsLogged() {
    try (var logs = new LogCapture()) {
      service.link("s", recipient, PHONE, CHAT, UUID.randomUUID());
      service.unlink(recipient);
      assertThat(logs.output())
          .doesNotContain(PHONE)
          .doesNotContain(CHAT)
          .doesNotContain(recipient.toString());
    }
  }
}
