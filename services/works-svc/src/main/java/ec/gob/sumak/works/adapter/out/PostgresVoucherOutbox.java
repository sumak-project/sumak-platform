package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.messaging.JdbcOutbox;
import ec.gob.sumak.messaging.PendingEvent;
import ec.gob.sumak.works.application.port.OutboxMessage;
import ec.gob.sumak.works.application.port.PaymentVoucherRegistered;
import ec.gob.sumak.works.application.port.VoucherOutbox;
import ec.gob.sumak.works.application.port.WorkStoreException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends {@code PaymentVoucherRegistered} to the transactional outbox. The relay is the one of
 * {@link PostgresOutboxStore}: it leases every pending row whatever its type. The ordering key is
 * the certificate; the unique outbox key allows one registration fact per certificate version.
 */
final class PostgresVoucherOutbox extends JdbcOutbox<PostgresVoucherOutbox.Row, OutboxMessage>
    implements VoucherOutbox {
  static final String EVENT_TYPE = "PaymentVoucherRegistered";
  private static final Logger LOG = LoggerFactory.getLogger(PostgresVoucherOutbox.class);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  PostgresVoucherOutbox(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(
            LOG,
            PostgresOutboxStore.LEASE,
            "aggregate_ref",
            OutboxMessage::new,
            WorkStoreException::new));
  }

  @Override
  public void add(PaymentVoucherRegistered event) {
    var payload = new LinkedHashMap<String, Object>();
    payload.put("eventId", event.eventId().toString());
    payload.put("occurredAt", event.occurredAt().toString());
    payload.put("aggregateId", event.certificateRef().toString());
    payload.put("aggregateVersion", event.version());
    payload.put("certificateRef", event.certificateRef().toString());
    payload.put("workRef", event.workRef().toString());
    payload.put("lineRef", event.lineRef().toString());
    payload.put("requestRef", event.requestRef().toString());
    payload.put("claimedAmount", event.claimedAmount().toPlainString());
    payload.put("state", "PENDING_FUNDS");
    payload.put("version", event.version());
    var row =
        new Row(
            event.eventId(),
            event.certificateRef(),
            event.version(),
            MAPPER.writeValueAsString(payload),
            event.occurredAt());
    if (!append(row)) {
      // The unique voucher row makes this unreachable; never keep a voucher without its event.
      throw new IllegalStateException("outbox already holds this voucher registration");
    }
  }

  /** One row of the outbox table. */
  record Row(
      UUID eventId, UUID aggregateRef, long aggregateVersion, String envelope, Instant occurredAt)
      implements PendingEvent {
    @Override
    public String aggregateType() {
      return "PaymentVoucher";
    }

    @Override
    public String eventType() {
      return EVENT_TYPE;
    }

    @Override
    public int schemaVersion() {
      return 1;
    }
  }
}
