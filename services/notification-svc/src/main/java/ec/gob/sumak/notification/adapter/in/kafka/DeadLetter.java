package ec.gob.sumak.notification.adapter.in.kafka;

import ec.gob.sumak.messaging.QuarantinedRecord;

/**
 * What the dead-letter topic carries: ids, error code and digest only. No payload, no account
 * reference, no PII (docs/11_Contratos/01).
 */
record DeadLetter(
    String eventId,
    String errorCode,
    String digest,
    String sourceTopic,
    int sourcePartition,
    long sourceOffset)
    implements QuarantinedRecord {}
