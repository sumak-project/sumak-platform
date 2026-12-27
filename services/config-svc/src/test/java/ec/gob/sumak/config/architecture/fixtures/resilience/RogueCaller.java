package ec.gob.sumak.config.architecture.fixtures.resilience;

/** Violating fixture: reaches the raw adapter directly instead of through its decorator. */
public final class RogueCaller {
  Object use() {
    return new RawOutboundAdapter();
  }
}
