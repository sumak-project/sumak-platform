package ec.gob.sumak.config.application.port;

import ec.gob.sumak.messaging.RelayStore;

/** Relay side of the outbox of this service. */
public interface OutboxStore extends RelayStore<OutboxMessage> {}
