package ec.gob.sumak.budget.adapter.in.kafka;

import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.QuarantinedRecord;
import org.apache.kafka.clients.consumer.ConsumerRecord;

/** Where a refused record came from, why and its digest; never its content. */
record QuarantinedFundsRequest(
    String errorCode, String digest, String sourceTopic, int sourcePartition, long sourceOffset)
    implements QuarantinedRecord {
  static QuarantinedFundsRequest of(ConsumerRecord<String, byte[]> record, String errorCode) {
    return new QuarantinedFundsRequest(
        errorCode,
        ConsumedRecords.sha256(record.value()),
        record.topic(),
        record.partition(),
        record.offset());
  }

  /** A refused record has no trusted event id, so its source position stands in. */
  @Override
  public String eventId() {
    return sourcePartition + "-" + sourceOffset;
  }
}
