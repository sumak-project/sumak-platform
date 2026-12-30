package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Wires the InstallBallotSnapshot client. Without a ballot target or a service credential the
 * opening is refused with {@code BALLOT_UNAVAILABLE} (fail closed). TLS is used unless plaintext is
 * allowed (local only). All values come from the injected environment.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class BallotClientConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(BallotClientConfiguration.class);

  @Bean
  BallotChannel ballotChannel(
      @Value("${sumak.vote-eligibility.ballot.grpc-target:}") String target,
      @Value("${sumak.vote-eligibility.ballot.allow-plaintext:false}") boolean allowPlaintext) {
    if (target.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "ballot_client_config")
          .addKeyValue("error_code", "BALLOT_TARGET_MISSING")
          .log("No ballot gRPC target configured: opening a vote process will be refused");
      return new BallotChannel(null);
    }
    var builder = ManagedChannelBuilder.forTarget(target);
    if (allowPlaintext) {
      builder.usePlaintext();
    } else {
      builder.useTransportSecurity();
    }
    return new BallotChannel(builder.build());
  }

  @Bean
  BallotSnapshotInstaller ballotSnapshotInstaller(
      BallotChannel ballot,
      @Value("${sumak.vote-eligibility.ballot.service-token:}") String serviceToken,
      @Value("${sumak.vote-eligibility.ballot.timeout:PT2S}") Duration timeout,
      @Value("${sumak.vote-eligibility.ballot.resilience.timeout:PT3S}") Duration attemptTimeout,
      @Value("${sumak.vote-eligibility.ballot.resilience.attempts:3}") int attempts,
      @Value("${sumak.vote-eligibility.ballot.resilience.retry-delay:PT0.2S}") Duration retryDelay,
      @Value("${sumak.vote-eligibility.ballot.resilience.failure-threshold:5}")
          int failureThreshold,
      @Value("${sumak.vote-eligibility.ballot.resilience.open-duration:PT30S}")
          Duration openDuration,
      SumakObservability observability) {
    if (ballot.channel() == null || serviceToken.isBlank()) {
      if (ballot.channel() != null) {
        LOG.atWarn()
            .addKeyValue("operation", "ballot_client_config")
            .addKeyValue("error_code", "BALLOT_TOKEN_MISSING")
            .log("No ballot service credential configured: opening will be refused");
      }
      return request -> {
        throw new BallotUnavailableException();
      };
    }
    return new ResilientBallotSnapshotInstaller(
        new GrpcBallotSnapshotInstaller(ballot.channel(), serviceToken, timeout),
        new BallotResilienceSettings(
            attemptTimeout, attempts, retryDelay, failureThreshold, openDuration),
        ResilienceTelemetry.of(observability));
  }

  /** Owns the channel, which is absent while the ballot target is not configured. */
  record BallotChannel(ManagedChannel channel) implements AutoCloseable {
    @Override
    public void close() {
      if (channel != null) {
        channel.shutdownNow();
      }
    }
  }
}
