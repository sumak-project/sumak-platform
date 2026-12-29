package ec.gob.sumak.registry.domain;

/** A domain invariant was violated. The message names the rule, never the offending value. */
public class InvalidRegistryDataException extends RuntimeException {
  public InvalidRegistryDataException(String rule) {
    super(rule);
  }
}
