package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.messaging.JdbcInbox;
import ec.gob.sumak.works.application.port.VoucherInbox;
import ec.gob.sumak.works.application.port.WorkStoreException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** The shared {@link JdbcInbox} seen through the port of this service. */
final class PostgresVoucherInbox implements VoucherInbox {
  private final JdbcInbox inbox;

  PostgresVoucherInbox(JdbcTemplate jdbc) {
    this.inbox = new JdbcInbox(jdbc, WorkStoreException::new);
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
