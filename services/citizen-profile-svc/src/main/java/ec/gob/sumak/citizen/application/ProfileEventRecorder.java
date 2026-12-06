package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.OutboxEvent;
import ec.gob.sumak.citizen.application.port.OutboxWriter;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.time.Clock;
import java.util.Collection;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Builds the restricted citizen-profile events (CitizenProfileCompleted, CitizenProfileUpdated,
 * ConsentChanged) and appends them to the outbox. It must run inside the unit of work that changes
 * the profile, so exactly one row commits with the change. Payloads hold references, status codes
 * and field names only: never a display name, cedula, contact data or a field value. The recorder
 * is the single place that knows the envelope; consent storage is outside this slice, so {@link
 * #consentChanged} is available to the future consent use case.
 */
public final class ProfileEventRecorder {
  private static final Logger LOG = LoggerFactory.getLogger(ProfileEventRecorder.class);
  private static final String OPERATION = "record_profile_event";

  public static final String AGGREGATE_TYPE = "citizen_profile";
  public static final String PRODUCER = "citizen-profile-svc";
  public static final String COMPLETED = "CitizenProfileCompleted";
  public static final String UPDATED = "CitizenProfileUpdated";
  public static final String CONSENT_CHANGED = "ConsentChanged";
  public static final int SCHEMA_VERSION = 1;
  public static final int MAX_CHANGED_FIELDS = 100;

  private static final Pattern CODE = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
  private static final Pattern PURPOSE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");
  private static final Pattern UUID_TEXT =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

  private final OutboxWriter outbox;
  private final Clock clock;
  private final String environment;
  private final Supplier<UUID> ids;

  public ProfileEventRecorder(OutboxWriter outbox, Clock clock, String environment) {
    this(outbox, clock, environment, UUID::randomUUID);
  }

  public ProfileEventRecorder(
      OutboxWriter outbox, Clock clock, String environment, Supplier<UUID> ids) {
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.environment = DeploymentEnvironment.normalize(environment);
    this.ids = Objects.requireNonNull(ids, "ids");
  }

  /** The profile became complete (status as of the change). */
  public void completed(UUID citizenRef, ProfileStatus status, long version) {
    String payload =
        "{\"citizenRef\":"
            + quote(citizenRef.toString())
            + ",\"status\":"
            + quote(status.name())
            + ",\"version\":"
            + quote(Long.toString(version))
            + "}";
    append(COMPLETED, citizenRef, version, payload);
  }

  /** Profile fields changed; only their codes travel, never their values. */
  public void updated(UUID citizenRef, Collection<String> changedFieldCodes, long version) {
    if (changedFieldCodes.isEmpty() || changedFieldCodes.size() > MAX_CHANGED_FIELDS) {
      throw new IllegalArgumentException("changedFieldCodes must hold 1 to 100 codes");
    }
    var codes = new TreeSet<String>();
    for (String code : changedFieldCodes) {
      if (code == null || !CODE.matcher(code).matches()) {
        throw new IllegalArgumentException("changed field code is not a field name");
      }
      codes.add(code);
    }
    var list = new StringBuilder("[");
    for (String code : codes) {
      if (list.length() > 1) {
        list.append(',');
      }
      list.append(quote(code));
    }
    list.append(']');
    String payload =
        "{\"changedFieldCodes\":"
            + list
            + ",\"citizenRef\":"
            + quote(citizenRef.toString())
            + ",\"version\":"
            + quote(Long.toString(version))
            + "}";
    append(UPDATED, citizenRef, version, payload);
  }

  /** A consent decision changed; {@code consentRef} identifies the consent record. */
  public void consentChanged(
      UUID citizenRef, String purpose, boolean granted, UUID consentRef, long version) {
    if (purpose == null || !PURPOSE.matcher(purpose).matches()) {
      throw new IllegalArgumentException("purpose must be a short code");
    }
    String payload =
        "{\"citizenRef\":"
            + quote(citizenRef.toString())
            + ",\"consentRef\":"
            + quote(consentRef.toString())
            + ",\"granted\":"
            + granted
            + ",\"purpose\":"
            + quote(purpose)
            + ",\"version\":"
            + quote(Long.toString(version))
            + "}";
    append(CONSENT_CHANGED, citizenRef, version, payload);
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
