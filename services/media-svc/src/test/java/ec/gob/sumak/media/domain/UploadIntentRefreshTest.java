package ec.gob.sumak.media.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** RF-MEDIA-03: the same intention gets a new expiry, never a new intent. */
class UploadIntentRefreshTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

  private static UploadIntent issued() {
    return UploadIntent.issue(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        1024,
        "image/jpeg",
        "a".repeat(64),
        NOW.plusSeconds(300),
        NOW);
  }

  @Test
  void refreshKeepsTheIdentityAndMovesTheExpiry() {
    var intent = issued();
    var later = NOW.plusSeconds(1000);
    var refreshed = intent.refreshed(later.minusSeconds(300), later);
    assertThat(refreshed.id()).isEqualTo(intent.id());
    assertThat(refreshed.mediaId()).isEqualTo(intent.mediaId());
    assertThat(refreshed.expiresAt()).isEqualTo(later);
    assertThat(refreshed.status()).isEqualTo(IntentStatus.ISSUED);
    assertThat(refreshed.version()).isEqualTo(intent.version() + 1);
  }

  @Test
  void anExpiredButStillIssuedIntentCanBeRefreshed() {
    var intent = issued();
    assertThat(intent.isExpiredAt(NOW.plusSeconds(400))).isTrue();
    assertThat(intent.refreshed(NOW.plusSeconds(400), NOW.plusSeconds(700)).status())
        .isEqualTo(IntentStatus.ISSUED);
  }

  @Test
  void aClosedIntentCannotBeRefreshed() {
    assertThatThrownBy(() -> issued().confirmed(NOW).refreshed(NOW, NOW.plusSeconds(10)))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> issued().aborted(NOW).refreshed(NOW, NOW.plusSeconds(10)))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(
            () -> issued().expired(NOW.plusSeconds(400)).refreshed(NOW, NOW.plusSeconds(10)))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void theNewExpiryMustBeAfterNow() {
    assertThatThrownBy(() -> issued().refreshed(NOW, NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
