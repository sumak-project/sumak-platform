package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.AuthorizeConfigAccessService;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Without an Identity target every request is refused. TLS is used unless plaintext is allowed. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class CallerAuthorityConfiguration {

  @Bean
  IdentityChannel identityChannel(
      @Value("${sumak.config.identity.grpc-target:}") String target,
      @Value("${sumak.config.identity.allow-plaintext:false}") boolean allowPlaintext) {
    if (target.isBlank()) {
      return new IdentityChannel(null);
    }
    var builder = ManagedChannelBuilder.forTarget(target);
    if (allowPlaintext) {
      builder.usePlaintext();
    } else {
      builder.useTransportSecurity();
    }
    return new IdentityChannel(builder.build());
  }

  @Bean
  CallerAuthority callerAuthority(
      IdentityChannel identity,
      @Value("${sumak.config.identity.timeout:PT2S}") Duration timeout,
      @Value("${sumak.config.identity.resilience.timeout:PT3S}") Duration attemptTimeout,
      @Value("${sumak.config.identity.resilience.attempts:2}") int attempts,
      @Value("${sumak.config.identity.resilience.retry-delay:PT0.1S}") Duration retryDelay,
      @Value("${sumak.config.identity.resilience.failure-threshold:5}") int failureThreshold,
      @Value("${sumak.config.identity.resilience.open-duration:PT30S}") Duration openDuration,
      SumakObservability observability) {
    if (identity.channel() == null) {
      return token -> {
        throw new CallerAuthorityUnavailableException();
      };
    }
    // Decorator: timeout, circuit breaker and retry of the idempotent read (SCRUM-355, ADR-0003).
    return new ResilientCallerAuthority(
        new IdentityGrpcCallerAuthority(identity.channel(), timeout),
        new ResilienceSettings(
            attemptTimeout, attempts, retryDelay, failureThreshold, openDuration),
        ResilienceTelemetry.of(observability));
  }

  @Bean
  AuthorizeConfigAccessService authorizeConfigAccessService(CallerAuthority authority) {
    return new AuthorizeConfigAccessService(authority);
  }

  /** Owns the channel, which is absent while Identity is not configured. */
  record IdentityChannel(ManagedChannel channel) implements AutoCloseable {
    @Override
    public void close() {
      if (channel != null) {
        channel.shutdownNow();
      }
    }
  }
}
