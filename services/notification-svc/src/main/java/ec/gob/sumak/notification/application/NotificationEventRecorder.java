package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.OutboxEvent;
import ec.gob.sumak.notification.application.port.OutboxWriter;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Builds the restricted notification events (NotificationCreated, NotificationRead) in the ADR-0011
 * envelope and appends them to the outbox. It must run inside the unit of work that changes the
 * inbox row, so exactly one outbox row commits with the change. Payloads hold references, the
 * template code and versions only: never variable values, the rendered text or contact data. The
 * Kafka key is the recipient reference (carried in the payload). This class is the single place
 * that knows the envelope.
 */
public final class NotificationEventRecorder {
  private static final Logger LOG = LoggerFactory.getLogger(NotificationEventRecorder.class);
  private static final String OPERATION = "record_notification_event";

  public static final String AGGREGATE_TYPE = "notification";
  public static final String PRODUCER = "notification-svc";
  public static final String CREATED_EVENT = "NotificationCreated";
  public static final String READ_EVENT = "NotificationRead";
  public static final int SCHEMA_VERSION = 1;

  private static final Pattern TYPE = Pattern.compile("[A-Z][A-Z0-9_]{0,44}");
  private static final Pattern UUID_TEXT =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

  private final OutboxWriter outbox;
  private final Clock clock;
  private final String environment;
  private final Supplier<UUID> ids;

  public NotificationEventRecorder(OutboxWriter outbox, Clock clock, String environment) {
    this(outbox, clock, environment, UUID::randomUUID);
  }

  public NotificationEventRecorder(
      OutboxWriter outbox, Clock clock, String environment, Supplier<UUID> ids) {
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.environment = DeploymentEnvironment.normalize(environment);
    this.ids = Objects.requireNonNull(ids, "ids");
  }

  /** A new inbox notification was stored; {@code type} is its template code. */
  public void created(UUID notificationRef, UUID recipientRef, String type, long version) {
    if (type == null || !TYPE.matcher(type).matches()) {
      throw new IllegalArgumentException("type must be a template code");
    }
    String payload =
        "{\"notificationRef\":"
            + quote(notificationRef.toString())
            + ",\"recipientRef\":"
            + quote(recipientRef.toString())
            + ",\"type\":"
            + quote(type)
            + ",\"version\":"
            + quote(Long.toString(version))
            + "}";
    append(CREATED_EVENT, notificationRef, version, payload);
  }

  /** The recipient read the notification for the first time. */
  public void read(UUID notificationRef, UUID recipientRef, Instant readAt, long version) {
    String payload =
        "{\"notificationRef\":"
            + quote(notificationRef.toString())
            + ",\"readAt\":"
            + quote(readAt.toString())
            + ",\"recipientRef\":"
            + quote(recipientRef.toString())
            + ",\"version\":"
            + quote(Long.toString(version))
            + "}";
    append(READ_EVENT, notificationRef, version, payload);
  }

  private void append(String eventType, UUID aggregateRef, long version, String payload) {
    if (version < 1) {
      throw new IllegalArgumentException("version must be positive");
    }
    var eventId = ids.get();
    var occurredAt = clock.instant();
    var envelope = new StringBuilder("{\"aggregateRef\":").append(quote(aggregateRef.toString()));
    envelope
        .append(",\"aggregateType\":")
        .append(quote(AGGREGATE_TYPE))
        .append(",\"aggregateVersion\":")
        .append(quote(Long.toString(version)))
        .append(",\"audience\":\"restricted\"");
    String correlation = MDC.get("correlation_id");
    if (correlation != null && UUID_TEXT.matcher(correlation).matches()) {
      envelope.append(",\"correlationId\":").append(quote(correlation));
    }
    envelope
        .append(",\"environment\":")
        .append(quote(environment))
        .append(",\"eventId\":")
        .append(quote(eventId.toString()))
        .append(",\"eventType\":")
        .append(quote(eventType))
        .append(",\"occurredAt\":")
        .append(quote(occurredAt.toString()))
        .append(",\"payload\":")
        .append(payload)
        .append(",\"producer\":")
        .append(quote(PRODUCER))
        .append(",\"schemaVersion\":")
        .append(SCHEMA_VERSION)
        .append('}');
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("recording outbox event type={} version={}", eventType, version);
    boolean added =
        outbox.append(
            new OutboxEvent(
                eventId,
                AGGREGATE_TYPE,
                aggregateRef,
                version,
                eventType,
                SCHEMA_VERSION,
                envelope.toString(),
                occurredAt));
    if (added) {
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("outbox event recorded type={} event_id={}", eventType, eventId);
    } else {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "OUTBOX_EVENT_ALREADY_RECORDED")
          .log("outbox event already recorded type={} version={}", eventType, version);
    }
  }

  /** JSON string literal; inputs are codes and ids, but escaping keeps the envelope valid. */
  static String quote(String value) {
    var out = new StringBuilder("\"");
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    return out.append('"').toString();
  }
}
