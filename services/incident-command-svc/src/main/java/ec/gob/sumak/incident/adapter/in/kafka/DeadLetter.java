package ec.gob.sumak.incident.adapter.in.kafka;

import ec.gob.sumak.messaging.QuarantinedRecord;

record DeadLetter(
    String eventId,
    String errorCode,
    String digest,
    String sourceTopic,
    int sourcePartition,
    long sourceOffset)
    implements QuarantinedRecord {}
