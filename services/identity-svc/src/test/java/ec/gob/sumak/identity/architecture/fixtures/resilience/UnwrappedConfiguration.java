package ec.gob.sumak.identity.architecture.fixtures.resilience;

import ec.gob.sumak.identity.application.port.IdentityProviderSessions;

/** Violating fixture: wiring that publishes the raw adapter as the port. */
public final class UnwrappedConfiguration {
  IdentityProviderSessions sessions() {
    return new RawOutboundAdapter();
  }
}
