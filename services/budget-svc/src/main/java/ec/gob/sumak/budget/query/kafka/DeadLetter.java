package ec.gob.sumak.budget.query.kafka;

import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.QuarantinedRecord;
import org.apache.kafka.clients.consumer.ConsumerRecord;

/** What is quarantined: where the record came from, why and its digest; never the payload. */
record DeadLetter(
    String errorCode, String digest, String sourceTopic, int sourcePartition, long sourceOffset)
    implements QuarantinedRecord {
  DeadLetter(ConsumerRecord<String, byte[]> record, String errorCode) {
    this(
        errorCode,
        ConsumedRecords.sha256(record.value()),
        record.topic(),
        record.partition(),
        record.offset());
  }

  /** The record has no usable event id when it is quarantined, so the source position stands in. */
  @Override
  public String eventId() {
    return sourcePartition + "-" + sourceOffset;
  }

  @Override
  public String toString() {
    return "DeadLetter["
        + errorCode
        + " "
        + sourceTopic
        + "/"
        + sourcePartition
        + "@"
        + sourceOffset
        + "]";
  }
}
