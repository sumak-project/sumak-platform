package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.FundsOutbox;
import ec.gob.sumak.budget.application.port.FundsRejected;
import ec.gob.sumak.budget.application.port.FundsReserved;
import ec.gob.sumak.budget.application.port.OutboxMessage;
import ec.gob.sumak.messaging.JdbcOutbox;
import ec.gob.sumak.messaging.PendingEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends the funds outcome to the transactional outbox. The relay is the one of {@link
 * PostgresOutboxStore}: it leases every pending row whatever its type. One outcome per request is
 * enforced by the unique key (aggregate type, request, version, event type, destination).
 */
final class PostgresFundsOutbox extends JdbcOutbox<PostgresFundsOutbox.Row, OutboxMessage>
    implements FundsOutbox {
  static final String RESERVED = "FundsReserved";
  static final String REJECTED = "FundsRejected";
  private static final Logger LOG = LoggerFactory.getLogger(PostgresFundsOutbox.class);
  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  PostgresFundsOutbox(JdbcTemplate jdbc) {
    super(
        jdbc,
        new Binding<>(
            LOG,
            PostgresOutboxStore.LEASE,
            "aggregate_ref",
            OutboxMessage::new,
            BudgetStoreException::new));
  }

  @Override
  public void add(FundsReserved event) {
    var payload =
        envelope(event.eventId(), event.occurredAt(), event.requestRef(), event.version());
    payload.put("requestRef", event.requestRef().toString());
    payload.put("sourceKind", event.sourceKind());
    payload.put("sourceRef", event.sourceRef().toString());
    payload.put("commitmentRef", event.commitmentRef().toString());
    payload.put("amount", event.amount());
    payload.put("state", "RESERVED");
    payload.put("version", event.version());
    append(
        RESERVED,
        event.eventId(),
        event.requestRef(),
        event.version(),
        event.occurredAt(),
        payload);
  }

  @Override
  public void add(FundsRejected event) {
    var payload =
        envelope(event.eventId(), event.occurredAt(), event.requestRef(), event.version());
    payload.put("requestRef", event.requestRef().toString());
    payload.put("sourceKind", event.sourceKind());
    payload.put("sourceRef", event.sourceRef().toString());
    payload.put("reasonCode", event.reasonCode());
    payload.put("state", "REJECTED");
    payload.put("version", event.version());
    append(
        REJECTED,
        event.eventId(),
        event.requestRef(),
        event.version(),
        event.occurredAt(),
        payload);
  }

  private static Map<String, Object> envelope(
      UUID eventId, Instant occurredAt, UUID requestRef, long version) {
    var payload = new LinkedHashMap<String, Object>();
    payload.put("eventId", eventId.toString());
    payload.put("occurredAt", occurredAt.toString());
    payload.put("aggregateId", requestRef.toString());
    payload.put("aggregateVersion", version);
    return payload;
  }

  private void append(
      String type,
      UUID eventId,
      UUID requestRef,
      long version,
      Instant occurredAt,
      Map<String, Object> payload) {
    var row =
        new Row(type, eventId, requestRef, version, MAPPER.writeValueAsString(payload), occurredAt);
    if (!append(row)) {
      // The decision row is unique per request, so a second outcome cannot happen.
      throw new IllegalStateException("outbox already holds an outcome for this request");
    }
  }

  /** One row of the outbox table. */
  record Row(
      String eventType,
      UUID eventId,
      UUID aggregateRef,
      long aggregateVersion,
      String envelope,
      Instant occurredAt)
      implements PendingEvent {
    @Override
    public String aggregateType() {
      return "FundsRequest";
    }

    @Override
    public int schemaVersion() {
      return 1;
    }
  }
}
