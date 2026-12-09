package ec.gob.sumak.notification.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A fact received from another service or derived from an identity-provider event, reduced to what
 * notifications need. {@code payload} holds flat string fields of the original payload; the adapter
 * that parses the transport format decides which fields are copied.
 */
public record DomainEvent(
    UUID eventId,
    String eventType,
    Instant occurredAt,
    UUID aggregateRef,
    Map<String, String> payload) {
  public DomainEvent {
    if (eventId == null || eventType == null || occurredAt == null || aggregateRef == null) {
      throw new IllegalArgumentException("event identity fields must be present");
    }
    payload = payload == null ? Map.of() : Map.copyOf(payload);
  }

  /**
   * SHA-256 (lowercase hex) of the canonical content: event type, occurrence instant, aggregate and
   * the scalar payload fields sorted by name, each length-prefixed. The same fact always has the
   * same digest, whatever the transport format; the consumer inbox compares it to detect an event
   * id reused with another content.
   */
  public String digest() {
    var canonical = new StringBuilder();
    append(canonical, eventType);
    append(canonical, occurredAt.toString());
    append(canonical, aggregateRef.toString());
    for (var field : new TreeMap<>(payload).entrySet()) {
      append(canonical, field.getKey());
      append(canonical, field.getValue());
    }
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 is required by the platform", impossible);
    }
  }

  private static void append(StringBuilder out, String value) {
    out.append(value.length()).append(':').append(value).append('|');
  }
}
