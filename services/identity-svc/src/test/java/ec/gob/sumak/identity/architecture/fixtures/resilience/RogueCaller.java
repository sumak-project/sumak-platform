package ec.gob.sumak.identity.architecture.fixtures.resilience;

/** Violating fixture: reaches the raw adapter directly instead of through its decorator. */
public final class RogueCaller {
  Object use() {
    return new RawOutboundAdapter();
  }
}
