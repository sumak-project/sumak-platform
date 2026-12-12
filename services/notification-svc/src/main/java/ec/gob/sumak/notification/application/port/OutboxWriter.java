package ec.gob.sumak.notification.application.port;

/**
 * Write side of the outbox. It must be called inside {@link UnitOfWork#inTransaction} so the event
 * row commits or rolls back with the state change.
 */
public interface OutboxWriter {
  /**
   * Appends one event row.
   *
   * @return false when the same event (aggregate, version, type) was already recorded
   */
  boolean append(OutboxEvent event);
}
