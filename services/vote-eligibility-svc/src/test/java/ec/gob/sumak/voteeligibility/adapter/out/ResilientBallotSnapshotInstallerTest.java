package ec.gob.sumak.voteeligibility.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshot;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Resilience decorator (libs/sumak-resilience): bounded retry, breaker and timeout. */
class ResilientBallotSnapshotInstallerTest {
  private static final BallotInstallRequest REQUEST =
      new BallotInstallRequest(
          UUID.randomUUID(),
          UUID.randomUUID(),
          new EligibilitySnapshot(new byte[] {1}, "e".repeat(64), new byte[] {2}),
          List.of(new BallotInstallRequest.Option(UUID.randomUUID(), null)),
          Instant.parse("2027-01-10T08:00:00Z"),
          Instant.parse("2027-01-12T20:00:00Z"),
          "blind-v0",
          "rule");

  private static BallotResilienceSettings settings(int attempts, int threshold) {
    return new BallotResilienceSettings(
        Duration.ofSeconds(2), attempts, Duration.ofMillis(1), threshold, Duration.ofSeconds(30));
  }

  private static ResilientBallotSnapshotInstaller decorate(
      BallotSnapshotInstaller delegate, BallotResilienceSettings settings) {
    return new ResilientBallotSnapshotInstaller(delegate, settings, ResilienceTelemetry.noop());
  }

  @Test
  void retriesATransientOutageAndThenSucceeds() {
    var calls = new AtomicInteger();
    var installer =
        decorate(
            request -> {
              if (calls.incrementAndGet() < 3) {
                throw new BallotUnavailableException();
              }
            },
            settings(3, 10));
    installer.install(REQUEST);
    assertThat(calls).hasValue(3);
  }

  @Test
  void givesUpAfterTheBoundedAttemptsAsUnavailable() {
    var calls = new AtomicInteger();
    var installer =
        decorate(
            request -> {
              calls.incrementAndGet();
              throw new BallotUnavailableException();
            },
            settings(2, 10));
    assertThatThrownBy(() -> installer.install(REQUEST))
        .isInstanceOf(BallotUnavailableException.class);
    assertThat(calls).hasValue(2);
  }

  @Test
  void aRejectionIsAnAnswerSoItIsNeitherRetriedNorCountedByTheBreaker() {
    var calls = new AtomicInteger();
    var installer =
        decorate(
            request -> {
              calls.incrementAndGet();
              throw new BallotRejectedException("SNAPSHOT_CONFLICT");
            },
            settings(3, 1));
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> installer.install(REQUEST))
          .isInstanceOf(BallotRejectedException.class);
    }
    assertThat(calls).hasValue(3);
  }

  @Test
  void theCircuitOpensAfterTheThresholdAndStopsCallingTheBallot() {
    var calls = new AtomicInteger();
    var installer =
        decorate(
            request -> {
              calls.incrementAndGet();
              throw new BallotUnavailableException();
            },
            settings(1, 2));
    for (int i = 0; i < 5; i++) {
      assertThatThrownBy(() -> installer.install(REQUEST))
          .isInstanceOf(BallotUnavailableException.class);
    }
    assertThat(calls).hasValue(2);
  }
}
