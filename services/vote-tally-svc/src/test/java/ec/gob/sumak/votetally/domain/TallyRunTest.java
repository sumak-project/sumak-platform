package ec.gob.sumak.votetally.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TallyRunTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

  private static TallyRun pending() {
    return TallyRun.register(
        UUID.randomUUID(), UUID.randomUUID(), 1, "a".repeat(64), "scoring-3-2-1.v1", NOW);
  }

  @Test
  void startsPendingWithZeroBallots() {
    var run = pending();
    assertThat(run.status()).isEqualTo(TallyStatus.PENDING);
    assertThat(run.ballotCount()).isZero();
    assertThat(run.completedAt()).isEmpty();
    assertThat(run.errorCode()).isEmpty();
    assertThat(run.rowVersion()).isEqualTo(1);
  }

  @Test
  void happyPathPendingRunningVerifiedPublished() {
    var running = pending().start(NOW.plusSeconds(1));
    assertThat(running.status()).isEqualTo(TallyStatus.RUNNING);
    assertThat(running.startedAt()).isEqualTo(NOW.plusSeconds(1));
    var verified = running.verified(42, NOW.plusSeconds(2));
    assertThat(verified.status()).isEqualTo(TallyStatus.VERIFIED);
    assertThat(verified.ballotCount()).isEqualTo(42);
    assertThat(verified.completedAt()).contains(NOW.plusSeconds(2));
    var published = verified.published(NOW.plusSeconds(3));
    assertThat(published.status()).isEqualTo(TallyStatus.PUBLISHED);
    assertThat(published.rowVersion()).isEqualTo(4);
  }

  @Test
  void runningCanFailWithAnErrorCode() {
    var failed = pending().start(NOW).failed("MANIFEST_MISMATCH", NOW.plusSeconds(1));
    assertThat(failed.status()).isEqualTo(TallyStatus.FAILED);
    assertThat(failed.errorCode()).contains("MANIFEST_MISMATCH");
    assertThat(failed.completedAt()).contains(NOW.plusSeconds(1));
  }

  @Test
  void illegalTransitionsAreRejected() {
    var pending = pending();
    var running = pending.start(NOW);
    var verified = running.verified(1, NOW);
    var published = verified.published(NOW);
    var failed = running.failed("X_ERROR", NOW);
    assertThatThrownBy(() -> pending.verified(1, NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending.published(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending.failed("X_ERROR", NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> running.start(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> running.published(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> verified.start(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> verified.failed("X_ERROR", NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> published.start(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> published.published(NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> failed.start(NOW)).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> failed.verified(1, NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> failed.published(NOW)).isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void transitionsDoNotMutateTheOriginal() {
    var pending = pending();
    pending.start(NOW);
    assertThat(pending.status()).isEqualTo(TallyStatus.PENDING);
  }

  @Test
  void invalidInputsAreRejected() {
    var id = UUID.randomUUID();
    assertThatThrownBy(() -> TallyRun.register(id, id, 0, "a".repeat(64), "v1", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TallyRun.register(id, id, 1, "short", "v1", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TallyRun.register(id, id, 1, "A".repeat(64), "v1", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TallyRun.register(id, id, 1, "a".repeat(64), "", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TallyRun.register(id, id, 1, "a".repeat(64), "bad version!", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> pending().start(NOW).verified(-1, NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> pending().start(NOW).failed("lower case", NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
