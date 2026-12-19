package ec.gob.sumak.geo.adapter.in.kafka;

/** The record breaks the contract. The message names the field, never its value. */
class MalformedEventException extends Exception {
  private static final long serialVersionUID = 1L;

  MalformedEventException(String message) {
    super(message);
  }
}
