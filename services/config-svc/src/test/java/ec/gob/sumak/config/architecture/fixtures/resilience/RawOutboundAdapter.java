package ec.gob.sumak.config.architecture.fixtures.resilience;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthority;
import io.grpc.Channel;

/** Violating fixture: an outbound gRPC adapter with no resilience decorator around it. */
public final class RawOutboundAdapter implements CallerAuthority {
  private final Channel channel = null;

  @Override
  public Caller authenticate(String accessToken) {
    return channel == null ? null : null;
  }
}
