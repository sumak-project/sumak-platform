package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.application.port.EventPublicationException;
import ec.gob.sumak.incident.application.port.EventPublisher;
import ec.gob.sumak.incident.application.port.OutboxMessage;
import ec.gob.sumak.incident.application.port.OutboxStore;
import ec.gob.sumak.messaging.OutboxRelay;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Delivers the outbox at least once. */
public final class OutboxRelayService {
  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelayService.class);

  private final OutboxRelay<OutboxMessage> relay;

  public OutboxRelayService(
      OutboxStore store, EventPublisher publisher, Clock clock, int batchSize, Duration lease) {
    this.relay =
        new OutboxRelay<>(
            LOG,
            store,
            publisher::publish,
            EventPublicationException.class,
            clock,
            new OutboxRelay.Batch(batchSize, lease));
  }

  public int relayBatch() {
    return relay.relayBatch();
  }
}
