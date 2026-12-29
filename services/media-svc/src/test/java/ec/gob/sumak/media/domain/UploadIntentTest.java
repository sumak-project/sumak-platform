package ec.gob.sumak.media.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UploadIntentTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

  private static UploadIntent issued() {
    return UploadIntent.issue(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        1024,
        "image/jpeg",
        "a".repeat(64),
        NOW.plus(Duration.ofMinutes(5)),
        NOW);
  }

  @Test
  void isIssuedAndConfirmable() {
    var intent = issued();
    assertThat(intent.status()).isEqualTo(IntentStatus.ISSUED);
    var confirmed = intent.confirmed(NOW.plusSeconds(10));
    assertThat(confirmed.status()).isEqualTo(IntentStatus.CONFIRMED);
    assertThat(confirmed.completedAt()).isEqualTo(NOW.plusSeconds(10));
    assertThat(confirmed.version()).isEqualTo(2);
  }

  @Test
  void expiresOnlyAfterItsExpiry() {
    var intent = issued();
    assertThatThrownBy(() -> intent.expired(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThat(intent.expired(NOW.plus(Duration.ofMinutes(5))).status())
        .isEqualTo(IntentStatus.EXPIRED);
    assertThat(intent.isExpiredAt(NOW.plus(Duration.ofMinutes(5)))).isTrue();
    assertThat(intent.isExpiredAt(NOW)).isFalse();
  }

  @Test
  void canBeAbortedButNotAfterwards() {
    var aborted = issued().aborted(NOW);
    assertThat(aborted.status()).isEqualTo(IntentStatus.ABORTED);
    assertThatThrownBy(() -> aborted.confirmed(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> issued().confirmed(NOW).aborted(NOW))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void refusesNonPositiveSize() {
    assertThatThrownBy(
            () ->
                UploadIntent.issue(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    0,
                    "image/jpeg",
                    "a".repeat(64),
                    NOW.plusSeconds(1),
                    NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
