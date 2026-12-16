package ec.gob.sumak.notification.application.port;

import ec.gob.sumak.messaging.RelayStore;

/** Relay side of the outbox: lease, acknowledge, reschedule. */
public interface OutboxStore extends RelayStore<OutboxMessage> {}
