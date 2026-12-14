package ec.gob.sumak.citizen.application;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ConsentStore;
import ec.gob.sumak.citizen.application.port.IdempotencyStore;
import ec.gob.sumak.citizen.application.port.OutboxEvent;
import ec.gob.sumak.citizen.application.port.OutboxWriter;
import ec.gob.sumak.citizen.application.port.ProcessedEventStore;
import ec.gob.sumak.citizen.application.port.UnitOfWork;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ConsentDecision;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Test double: snapshot-and-restore transaction over in-memory maps. */
final class InMemoryStores
    implements CitizenProfileStore,
        ProcessedEventStore,
        UnitOfWork,
        OutboxWriter,
        IdempotencyStore,
        ConsentStore {
  final Map<UUID, CitizenProfile> profiles = new HashMap<>();
  final Map<UUID, String> inbox = new HashMap<>();
  final List<OutboxEvent> outbox = new ArrayList<>();
  final Map<String, Entry> commands = new HashMap<>();
  final List<ConsentDecision> consents = new ArrayList<>();
  RuntimeException outboxFailure;

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    var profileSnapshot = new HashMap<>(profiles);
    var inboxSnapshot = new HashMap<>(inbox);
    var outboxSnapshot = new ArrayList<>(outbox);
    var commandSnapshot = new HashMap<>(commands);
    var consentSnapshot = new ArrayList<>(consents);
    try {
      return work.get();
    } catch (RuntimeException failure) {
      profiles.clear();
      profiles.putAll(profileSnapshot);
      inbox.clear();
      inbox.putAll(inboxSnapshot);
      outbox.clear();
      outbox.addAll(outboxSnapshot);
      commands.clear();
      commands.putAll(commandSnapshot);
      consents.clear();
      consents.addAll(consentSnapshot);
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

  @Override
  public boolean append(OutboxEvent event) {
    if (outboxFailure != null) {
      throw outboxFailure;
    }
    boolean duplicate =
        outbox.stream()
            .anyMatch(
                known ->
                    known.aggregateRef().equals(event.aggregateRef())
                        && known.aggregateVersion() == event.aggregateVersion()
                        && known.eventType().equals(event.eventType()));
    return !duplicate && outbox.add(event);
  }

  static String key(UUID commandId, UUID accountRef, String operation) {
    return accountRef + "|" + operation + "|" + commandId;
  }

  @Override
  public Optional<Entry> find(UUID commandId, UUID accountRef, String operation) {
    return Optional.ofNullable(commands.get(key(commandId, accountRef, operation)));
  }

  @Override
  public void register(
      UUID commandId,
      UUID accountRef,
      String operation,
      String requestDigest,
      UUID resourceRef,
      long resultVersion,
      boolean changed) {
    commands.put(
        key(commandId, accountRef, operation),
        new Entry(requestDigest, resourceRef, resultVersion, changed));
  }

  @Override
  public Optional<ConsentDecision> latest(UUID citizenId, String purpose) {
    // Ties on decidedAt resolve to the last appended, like a monotonic clock would.
    return consents.stream()
        .filter(c -> c.citizenId().equals(citizenId) && c.purpose().equals(purpose))
        .max(Comparator.comparing(ConsentDecision::decidedAt));
  }

  @Override
  public void append(ConsentDecision decision) {
    consents.add(decision);
  }
}
