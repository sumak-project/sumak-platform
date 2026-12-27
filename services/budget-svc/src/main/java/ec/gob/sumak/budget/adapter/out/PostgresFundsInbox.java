package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.FundsInbox;
import ec.gob.sumak.messaging.JdbcInbox;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** The shared {@link JdbcInbox} seen through the port of this service. */
final class PostgresFundsInbox implements FundsInbox {
  private final JdbcInbox inbox;

  PostgresFundsInbox(JdbcTemplate jdbc) {
    this.inbox = new JdbcInbox(jdbc, BudgetStoreException::new);
  }

  @Override
  public Receipt register(UUID eventId, String eventType, String digest) {
    return switch (inbox.register(eventId, eventType, digest)) {
      case RECORDED -> Receipt.NEW;
      case DUPLICATE -> Receipt.DUPLICATE;
      case DIGEST_MISMATCH -> Receipt.CONFLICT;
    };
  }
}
