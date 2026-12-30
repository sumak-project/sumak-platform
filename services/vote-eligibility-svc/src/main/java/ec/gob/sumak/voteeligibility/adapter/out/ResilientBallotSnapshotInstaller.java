package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.resilience.CircuitBreakerConfig;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.OperationTimeoutException;
import ec.gob.sumak.resilience.ResiliencePipeline;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.resilience.RetriesExhaustedException;
import ec.gob.sumak.resilience.RetryConfig;
import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decorator over the gRPC client using {@code libs/sumak-resilience}. InstallBallotSnapshot is
 * IDEMPOTENT (by command id and by process hash), so it gets a timeout per attempt, bounded retry
 * with backoff and a circuit breaker. A rejection is an answer from the urna: it is neither retried
 * nor counted against the breaker. Every infrastructure failure reaches the use case as {@link
 * BallotUnavailableException}.
 */
final class ResilientBallotSnapshotInstaller implements BallotSnapshotInstaller {
  private static final Logger LOG = LoggerFactory.getLogger(ResilientBallotSnapshotInstaller.class);
  private static final String OPERATION = "ballot_install_snapshot";

  private final BallotSnapshotInstaller delegate;
  private final ResiliencePipeline pipeline;

  ResilientBallotSnapshotInstaller(
      BallotSnapshotInstaller delegate,
      BallotResilienceSettings settings,
      ResilienceTelemetry telemetry) {
    this.delegate = Objects.requireNonNull(delegate, "delegate");
    Objects.requireNonNull(settings, "settings");
    this.pipeline =
        ResiliencePipeline.builder("vote-ballot-install-snapshot", Idempotency.IDEMPOTENT)
            .telemetry(telemetry)
            .retry(
                new RetryConfig(
                    settings.attempts(),
                    settings.retryDelay(),
                    2.0,
                    settings.retryDelay().multipliedBy(10),
                    ResilientBallotSnapshotInstaller::isDependencyFailure))
            .circuitBreaker(
                new CircuitBreakerConfig(
                    settings.failureThreshold(),
                    settings.openDuration(),
                    1,
                    ResilientBallotSnapshotInstaller::isDependencyFailure))
            .timeout(settings.timeout())
            .build();
  }

  private static boolean isDependencyFailure(Throwable failure) {
    return failure instanceof BallotUnavailableException
        || failure instanceof OperationTimeoutException;
  }

  @Override
  public void install(BallotInstallRequest request) {
    try {
      pipeline.execute(
          () -> {
            delegate.install(request);
            return null;
          });
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "BALLOT_CIRCUIT_OPEN")
          .log("InstallBallotSnapshot refused by the circuit breaker");
      throw new BallotUnavailableException();
    } catch (RetriesExhaustedException | OperationTimeoutException failed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "BALLOT_RETRIES_EXHAUSTED")
          .log("InstallBallotSnapshot failed after bounded retries");
      throw new BallotUnavailableException();
    }
  }
}
