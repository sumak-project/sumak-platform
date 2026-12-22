package ec.gob.sumak.incident.application.port;

/** Publishes one outbox event; returns only when the broker acknowledged it. */
public interface EventPublisher {
  void publish(OutboxMessage message);
}
