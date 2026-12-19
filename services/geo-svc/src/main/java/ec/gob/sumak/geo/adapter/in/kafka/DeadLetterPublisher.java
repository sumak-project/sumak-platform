package ec.gob.sumak.geo.adapter.in.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;

/** The contract keeps the rejected event itself in the restricted, 24 hour dead-letter topic. */
interface DeadLetterPublisher {
  class DeadLetterException extends Exception {
    private static final long serialVersionUID = 1L;

    DeadLetterException(Throwable cause) {
      super("dead-letter publication was not acknowledged", cause);
    }
  }

  void publish(ConsumerRecord<String, byte[]> record, String errorCode) throws DeadLetterException;
}
