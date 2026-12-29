package ec.gob.sumak.config.architecture.fixtures.resilience;

import ec.gob.sumak.config.application.port.CallerAuthority;

/** Violating fixture: wiring that publishes the raw adapter as the port. */
public final class UnwrappedConfiguration {
  CallerAuthority authority() {
    return new RawOutboundAdapter();
  }
}
