package ec.gob.sumak.notification.application.port;

public interface EventPublisher {
  /**
   * Delivers the event and returns only after the broker acknowledged it.
   *
   * @throws EventPublicationException if no acknowledgement was received
   */
  void publish(OutboxMessage message);
}
