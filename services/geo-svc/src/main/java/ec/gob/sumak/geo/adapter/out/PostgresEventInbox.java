package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.geo.application.GeoStoreException;
import ec.gob.sumak.geo.application.port.EventInbox;
import ec.gob.sumak.messaging.JdbcInbox;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** The shared inbox; it logs duplicates, mismatches and store failures. */
final class PostgresEventInbox implements EventInbox {
  private final JdbcInbox inbox;

  PostgresEventInbox(JdbcTemplate jdbc) {
    this.inbox =
        new JdbcInbox(jdbc, failure -> new GeoStoreException("inbox operation failed", failure));
  }

  @Override
  public Registration register(UUID eventId, String eventType, String payloadDigest) {
    return Registration.valueOf(inbox.register(eventId, eventType, payloadDigest).name());
  }
}
