package ec.gob.sumak.notification.application.port;

import ec.gob.sumak.notification.domain.InboxNotification;
import ec.gob.sumak.notification.domain.MessageTemplate;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the inbox and of the templates it references (own database only). */
public interface InboxStore {

  /** An inbox row joined with its template text (null template when it was removed). */
  record Entry(InboxNotification notification, MessageTemplate template) {}

  /** Keyset position: rows strictly older than (createdAt, id) are returned. */
  record Position(Instant createdAt, UUID id) {}

  Optional<MessageTemplate> findActiveTemplate(String code, String channel, String language);

  Optional<InboxNotification> findByNaturalKey(UUID recipientRef, UUID eventRef, String type);

  /** Reads and, inside a transaction, locks the row until commit. */
  Optional<InboxNotification> lockById(UUID id);

  /** Fails with {@link StaleNotificationException} when the natural key already exists. */
  void insert(InboxNotification notification);

  /** Guarded by the previous row version; throws when another writer won. */
  void update(InboxNotification next, long expectedRowVersion);

  /** Newest first; {@code after} may be null; returns at most {@code limit} entries. */
  List<Entry> list(UUID recipientRef, boolean unreadOnly, Position after, int limit);

  long countUnread(UUID recipientRef);
}
