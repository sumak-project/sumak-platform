package ec.gob.sumak.config.adapter.in;

/** A stored number cannot be carried by {@code google.protobuf.Struct} without losing precision. */
final class UnrepresentableValueException extends RuntimeException {}
