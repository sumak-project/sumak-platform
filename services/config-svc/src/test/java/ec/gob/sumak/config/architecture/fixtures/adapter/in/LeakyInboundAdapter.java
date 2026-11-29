package ec.gob.sumak.config.architecture.fixtures.adapter.in;

import ec.gob.sumak.config.architecture.fixtures.adapter.out.LeakyOutboundAdapter;

/** Violating fixture: inbound adapter using an outbound adapter. */
public final class LeakyInboundAdapter {
  LeakyOutboundAdapter outbound;
}
