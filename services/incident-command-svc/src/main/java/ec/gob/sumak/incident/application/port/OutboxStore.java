package ec.gob.sumak.incident.application.port;

import ec.gob.sumak.messaging.RelayStore;

/** Relay side of the outbox. */
public interface OutboxStore extends RelayStore<OutboxMessage> {}
