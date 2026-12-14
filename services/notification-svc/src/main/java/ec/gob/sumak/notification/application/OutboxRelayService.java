package ec.gob.sumak.notification.application;

import ec.gob.sumak.messaging.OutboxRelay;
import ec.gob.sumak.notification.application.port.EventPublicationException;
import ec.gob.sumak.notification.application.port.EventPublisher;
import ec.gob.sumak.notification.application.port.OutboxMessage;
import ec.gob.sumak.notification.application.port.OutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Delivers pending outbox events at least once through the shared {@link OutboxRelay}. */
public final class OutboxRelayService {
  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelayService.class);

  private final OutboxRelay<OutboxMessage> relay;

  /** The lease should outlast the delivery of a whole batch, or events may be sent twice. */
  public OutboxRelayService(
      OutboxStore store, EventPublisher publisher, Clock clock, int batchSize, Duration lease) {
    this.relay =
        new OutboxRelay<>(
            LOG,
            store,
            Objects.requireNonNull(publisher, "publisher")::publish,
            EventPublicationException.class,
            clock,
            new OutboxRelay.Batch(batchSize, lease));
  }

  /** Runs one batch and returns how many events were acknowledged. */
  public int relayBatch() {
    return relay.relayBatch();
  }

  static Duration delay(int priorAttempts) {
    return OutboxRelay.delay(priorAttempts);
  }
}
