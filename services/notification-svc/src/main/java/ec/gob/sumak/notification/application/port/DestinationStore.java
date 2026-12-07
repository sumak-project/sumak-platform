package ec.gob.sumak.notification.application.port;

import java.util.Optional;
import java.util.UUID;

/** Telegram destinations of recipients (own table {@code notification_destination}). */
public interface DestinationStore {
  enum UpsertResult {
    LINKED,
    UNCHANGED
  }

  Optional<String> activeChatId(UUID recipientRef);

  boolean hasActive(UUID recipientRef);

  /** Creates or replaces the destination; UNCHANGED when the same one was already active. */
  UpsertResult upsert(UUID id, UUID recipientRef, String phoneHash, String chatId);

  /** True when an active destination was deactivated. */
  boolean deactivate(UUID recipientRef);
}
