package ec.gob.sumak.registry.domain;

/** A lease operation refused because another worker holds the batch or no lease is held. */
public class LeaseHeldException extends RuntimeException {
  public LeaseHeldException(String message) {
    super(message);
  }
}
