package ec.gob.sumak.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * A pending outbox event leased to one relay. {@code key} is the ordering key, {@code payload} the
 * stored JSON, {@code attempts} the failed deliveries so far and {@code leaseUntil} identifies the
 * lease.
 */
public interface LeasedEvent {
  UUID eventId();

  UUID key();

  String eventType();

  String payload();

  int attempts();

  Instant leaseUntil();
}
