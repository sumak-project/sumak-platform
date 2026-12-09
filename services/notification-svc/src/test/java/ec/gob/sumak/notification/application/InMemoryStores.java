package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.IdempotencyStore;
import ec.gob.sumak.notification.application.port.InboxStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.notification.domain.InboxNotification;
import ec.gob.sumak.notification.domain.MessageTemplate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for unit tests: no database, synthetic data only. */
public final class InMemoryStores implements InboxStore, IdempotencyStore, UnitOfWork {
  public final Map<String, MessageTemplate> templates = new HashMap<>();
  public final Map<UUID, InboxNotification> inbox = new LinkedHashMap<>();
  public final Map<String, Record> idempotency = new HashMap<>();
  public int failures;
  public int calls;

  public void template(MessageTemplate template) {
    templates.put(template.code(), template);
  }

  /** Fails the next {@code count} store calls technically. */
  public void failNext(int count) {
    failures = count;
  }

  private void touch() {
    calls++;
    if (failures > 0) {
      failures--;
      throw new NotificationStoreException("down", new RuntimeException());
    }
  }

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    return work.get();
  }

  @Override
  public Optional<MessageTemplate> findActiveTemplate(
      String code, String channel, String language) {
    touch();
    return Optional.ofNullable(templates.get(code));
  }

  @Override
  public Optional<InboxNotification> findByNaturalKey(UUID recipient, UUID event, String type) {
    touch();
    return inbox.values().stream()
        .filter(
            n ->
                n.recipientRef().equals(recipient)
                    && n.eventRef().equals(event)
                    && n.messageType().equals(type))
        .findFirst();
  }

  @Override
  public Optional<InboxNotification> lockById(UUID id) {
    touch();
    return Optional.ofNullable(inbox.get(id));
  }

  @Override
  public void insert(InboxNotification notification) {
    touch();
    inbox.put(notification.id(), notification);
  }

  @Override
  public void update(InboxNotification next, long expectedRowVersion) {
    touch();
    var current = inbox.get(next.id());
    if (current == null || current.rowVersion() != expectedRowVersion) {
      throw new StaleNotificationException();
    }
    inbox.put(next.id(), next);
  }

  @Override
  public List<Entry> list(UUID recipient, boolean unreadOnly, Position after, int limit) {
    touch();
    var rows = new ArrayList<InboxNotification>();
    for (var n : inbox.values()) {
      if (!n.recipientRef().equals(recipient) || (unreadOnly && n.isRead())) {
        continue;
      }
      if (after != null
          && (n.createdAt().isAfter(after.createdAt())
              || (n.createdAt().equals(after.createdAt()) && n.id().compareTo(after.id()) >= 0))) {
        continue;
      }
      rows.add(n);
    }
    rows.sort(
        Comparator.comparing(InboxNotification::createdAt)
            .thenComparing(InboxNotification::id)
            .reversed());
    return rows.stream()
        .limit(limit)
        .map(n -> new Entry(n, templates.get(n.messageType())))
        .toList();
  }

  @Override
  public long countUnread(UUID recipient) {
    touch();
    return inbox.values().stream()
        .filter(n -> n.recipientRef().equals(recipient) && !n.isRead())
        .count();
  }

  @Override
  public Optional<Record> find(String scope, String operation, UUID commandId) {
    touch();
    return Optional.ofNullable(idempotency.get(scope + operation + commandId));
  }

  @Override
  public boolean register(
      String scope, String operation, UUID commandId, String digest, UUID resourceRef) {
    touch();
    return idempotency.putIfAbsent(scope + operation + commandId, new Record(digest, resourceRef))
        == null;
  }
}
