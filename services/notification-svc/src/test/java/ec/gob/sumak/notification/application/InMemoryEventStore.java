package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeliveryStore;
import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.EventInbox;
import ec.gob.sumak.notification.application.port.RecipientDirectory;
import ec.gob.sumak.notification.domain.InboxNotification;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** In-memory event ports for unit tests: no database, synthetic data only. */
public final class InMemoryEventStore
    implements EventInbox, DestinationStore, DeliveryStore, RecipientDirectory {
  public final Set<UUID> events = new HashSet<>();
  public final Map<UUID, String> chats = new LinkedHashMap<>();
  public final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
  public final Map<UUID, Status> statuses = new LinkedHashMap<>();
  public final Map<UUID, String> reasons = new LinkedHashMap<>();
  public final List<UUID> known = new ArrayList<>();
  private final InMemoryStores stores;

  public InMemoryEventStore(InMemoryStores stores) {
    this.stores = stores;
  }

  @Override
  public boolean register(UUID eventId, String eventType) {
    return events.add(eventId);
  }

  @Override
  public Optional<String> activeChatId(UUID recipientRef) {
    return Optional.ofNullable(chats.get(recipientRef));
  }

  @Override
  public boolean hasActive(UUID recipientRef) {
    return chats.containsKey(recipientRef);
  }

  @Override
  public UpsertResult upsert(UUID id, UUID recipientRef, String phoneHash, String chatId) {
    return chatId.equals(chats.put(recipientRef, chatId))
        ? UpsertResult.UNCHANGED
        : UpsertResult.LINKED;
  }

  @Override
  public boolean deactivate(UUID recipientRef) {
    return chats.remove(recipientRef) != null;
  }

  @Override
  public boolean insertPending(Delivery delivery) {
    if (deliveries.containsKey(delivery.id())) {
      return false;
    }
    deliveries.put(delivery.id(), delivery);
    statuses.put(delivery.id(), Status.PENDING);
    return true;
  }

  @Override
  public Optional<Delivery> claim(UUID deliveryId) {
    if (statuses.get(deliveryId) != Status.PENDING) {
      return Optional.empty();
    }
    var current = deliveries.get(deliveryId);
    var claimed =
        new Delivery(
            current.id(),
            current.eventRef(),
            current.recipientRef(),
            current.templateCode(),
            current.variables(),
            current.attempts() + 1);
    deliveries.put(deliveryId, claimed);
    statuses.put(deliveryId, Status.UNKNOWN);
    reasons.put(deliveryId, "IN_FLIGHT");
    return Optional.of(claimed);
  }

  @Override
  public void finish(UUID deliveryId, Status status, String reasonCode) {
    statuses.put(deliveryId, status);
    reasons.put(deliveryId, reasonCode);
  }

  @Override
  public List<UUID> stalePending(Instant before, int limit) {
    return statuses.entrySet().stream()
        .filter(e -> e.getValue() == Status.PENDING)
        .map(Map.Entry::getKey)
        .limit(limit)
        .toList();
  }

  @Override
  public List<UUID> knownRecipients(int limit) {
    var all = new java.util.LinkedHashSet<>(known);
    stores.inbox.values().forEach(n -> all.add(n.recipientRef()));
    all.addAll(chats.keySet());
    return all.stream().limit(limit).toList();
  }

  public List<InboxNotification> notificationsOf(UUID recipient) {
    return stores.inbox.values().stream().filter(n -> n.recipientRef().equals(recipient)).toList();
  }
}
