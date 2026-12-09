package ec.gob.sumak.notification.adapter.in;

import ec.gob.sumak.notification.application.port.DestinationStore;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** In-memory destinations for adapter tests. */
final class InMemoryDestinations implements DestinationStore {
  private record Entry(String phoneHash, String chatId, boolean active) {}

  private final Map<UUID, Entry> entries = new HashMap<>();

  @Override
  public Optional<String> activeChatId(UUID recipientRef) {
    return Optional.ofNullable(entries.get(recipientRef)).filter(Entry::active).map(Entry::chatId);
  }

  @Override
  public boolean hasActive(UUID recipientRef) {
    return activeChatId(recipientRef).isPresent();
  }

  @Override
  public UpsertResult upsert(UUID id, UUID recipientRef, String phoneHash, String chatId) {
    var next = new Entry(phoneHash, chatId, true);
    var previous = entries.put(recipientRef, next);
    return next.equals(previous) ? UpsertResult.UNCHANGED : UpsertResult.LINKED;
  }

  @Override
  public boolean deactivate(UUID recipientRef) {
    var current = entries.get(recipientRef);
    if (current == null || !current.active()) {
      return false;
    }
    entries.put(recipientRef, new Entry(current.phoneHash(), current.chatId(), false));
    return true;
  }
}
