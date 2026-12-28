package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.media.application.AuthorizeMediaAccessService;
import ec.gob.sumak.media.application.port.CallerAuthority;
import ec.gob.sumak.media.application.port.CallerAuthorityUnavailableException;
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
      @Value("${sumak.media.identity.grpc-target:}") String target,
      @Value("${sumak.media.identity.allow-plaintext:false}") boolean allowPlaintext) {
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
      IdentityChannel identity, @Value("${sumak.media.identity.timeout:PT2S}") Duration timeout) {
    if (identity.channel() == null) {
      return token -> {
        throw new CallerAuthorityUnavailableException();
      };
    }
    return new IdentityGrpcCallerAuthority(identity.channel(), timeout);
  }

  @Bean
  AuthorizeMediaAccessService authorizeMediaAccessService(CallerAuthority authority) {
    return new AuthorizeMediaAccessService(authority);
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
