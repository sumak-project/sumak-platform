package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProcessedEventStore;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Test double: snapshot-and-restore transaction over in-memory maps. */
final class InMemoryStores implements CitizenProfileStore, ProcessedEventStore, UnitOfWork {
  final Map<UUID, CitizenProfile> profiles = new HashMap<>();
  final Map<UUID, String> inbox = new HashMap<>();

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    var profileSnapshot = new HashMap<>(profiles);
    var inboxSnapshot = new HashMap<>(inbox);
    try {
      return work.get();
    } catch (RuntimeException failure) {
      profiles.clear();
      profiles.putAll(profileSnapshot);
      inbox.clear();
      inbox.putAll(inboxSnapshot);
      throw failure;
    }
  }

  @Override
  public Optional<CitizenProfile> lockByAccountRef(UUID accountRef) {
    return findByAccountRef(accountRef);
  }

  @Override
  public Optional<CitizenProfile> findByAccountRef(UUID accountRef) {
    return Optional.ofNullable(profiles.get(accountRef));
  }

  @Override
  public void insert(CitizenProfile profile) {
    profiles.put(profile.accountRef(), profile);
  }

  @Override
  public void update(CitizenProfile next, long expectedRowVersion) {
    profiles.put(next.accountRef(), next);
  }

  @Override
  public Optional<String> digestOf(UUID eventId) {
    return Optional.ofNullable(inbox.get(eventId));
  }

  @Override
  public boolean register(
      UUID eventId, String eventType, String digest, UUID accountRef, long aggregateVersion) {
    return inbox.putIfAbsent(eventId, digest) == null;
  }
}
