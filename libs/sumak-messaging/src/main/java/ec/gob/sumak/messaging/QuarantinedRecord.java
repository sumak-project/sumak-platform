package ec.gob.sumak.messaging;

/**
 * What the dead-letter topic carries: ids, error code and digest only. No payload, no account
 * reference, no PII (docs/11_Contratos/01).
 */
public interface QuarantinedRecord {
  String eventId();

  String errorCode();

  String digest();

  String sourceTopic();

  int sourcePartition();

  long sourceOffset();
}
