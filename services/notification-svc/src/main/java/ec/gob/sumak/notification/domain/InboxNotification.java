package ec.gob.sumak.notification.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent in-app notification (aggregate, table {@code notification_inbox}). Unique by
 * recipient, source event and message type. Contains only the allowed template variables.
 */
public record InboxNotification(
    UUID id,
    UUID recipientRef,
    UUID eventRef,
    UUID templateId,
    String messageType,
    Map<String, String> variables,
    Instant readAt,
    Instant createdAt,
    Instant updatedAt,
    long rowVersion) {

  public InboxNotification {
    variables = Map.copyOf(variables);
  }

  public static InboxNotification create(
      UUID id,
      UUID recipientRef,
      UUID eventRef,
      MessageTemplate template,
      Map<String, String> variables,
      Instant now) {
    return new InboxNotification(
        id,
        recipientRef,
        eventRef,
        template.id(),
        template.code(),
        variables,
        null,
        micros(now),
        micros(now),
        1);
  }

  public boolean isRead() {
    return readAt != null;
  }

  /** Marks the notification read; reading twice keeps the first read instant (idempotent). */
  public InboxNotification markRead(Instant now) {
    if (isRead()) {
      return this;
    }
    return new InboxNotification(
        id,
        recipientRef,
        eventRef,
        templateId,
        messageType,
        variables,
        micros(now),
        createdAt,
        micros(now),
        rowVersion + 1);
  }

  /** PostgreSQL stores microseconds; truncating keeps the value identical before and after. */
  private static Instant micros(Instant instant) {
    return instant.truncatedTo(ChronoUnit.MICROS);
  }

  public boolean belongsTo(UUID recipient) {
    return recipientRef.equals(recipient);
  }
}
