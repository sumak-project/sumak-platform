package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.CommandLog;
import ec.gob.sumak.works.application.port.EventOutbox;
import ec.gob.sumak.works.application.port.PublishedWorks;
import ec.gob.sumak.works.application.port.UnitOfWork;
import ec.gob.sumak.works.application.port.WorkChanged;
import ec.gob.sumak.works.application.port.WorkPublished;
import ec.gob.sumak.works.application.port.WorkRepository;
import ec.gob.sumak.works.domain.Work;
import ec.gob.sumak.works.domain.WorkStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Synthetic in-memory ports; no rollback, transactions are proven by the integration tests. */
public final class InMemoryWorks
    implements WorkRepository, CommandLog, EventOutbox, UnitOfWork, PublishedWorks {
  public final Map<UUID, Work> works = new LinkedHashMap<>();
  public final Map<String, Entry> commands = new HashMap<>();
  public final List<WorkPublished> events = new ArrayList<>();
  public final List<WorkChanged> changes = new ArrayList<>();

  public Work draft(UUID parish) {
    var work =
        new Work(UUID.randomUUID(), "Synthetic work", parish, WorkStatus.DRAFT, null, 0, 1, null);
    works.put(work.id(), work);
    return work;
  }

  public Work publishedAt(UUID parish, Instant at) {
    var work = draft(parish).publish(null, at);
    works.put(work.id(), work);
    return work;
  }

  @Override
  public Optional<Work> lock(UUID workRef) {
    return Optional.ofNullable(works.get(workRef));
  }

  @Override
  public void savePublication(Work previous, Work published, UUID actorRef) {
    works.put(published.id(), published);
  }

  @Override
  public Optional<Entry> find(UUID actorRef, String operation, UUID commandId) {
    return Optional.ofNullable(commands.get(actorRef + ":" + operation + ":" + commandId));
  }

  @Override
  public boolean record(UUID actorRef, String operation, UUID commandId, Entry entry) {
    return commands.putIfAbsent(actorRef + ":" + operation + ":" + commandId, entry) == null;
  }

  @Override
  public void add(WorkPublished event) {
    events.add(event);
  }

  @Override
  public void add(WorkChanged event) {
    changes.add(event);
  }

  @Override
  public void insert(Work draft, UUID actorRef) {
    works.put(draft.id(), draft);
  }

  @Override
  public void saveChange(Work previous, Work changed, UUID actorRef, String reason) {
    works.put(changed.id(), changed);
  }

  @Override
  public boolean cupInUse(String cup, UUID exceptWorkRef) {
    return works.values().stream()
        .anyMatch(
            w ->
                w.profile() != null
                    && w.profile().cup().equals(cup)
                    && !w.id().equals(exceptWorkRef));
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return work.get();
  }

  @Override
  public List<Work> published(UUID parishRef, Position after, int limit) {
    Comparator<Work> newestFirst =
        Comparator.comparing(Work::publishedAt).thenComparing(w -> w.id().toString()).reversed();
    return works.values().stream()
        .filter(w -> w.publishedAt() != null)
        .filter(w -> parishRef == null || w.parishRef().equals(parishRef))
        .sorted(newestFirst)
        .filter(
            w ->
                after == null
                    || w.publishedAt().isBefore(after.publishedAt())
                    || w.publishedAt().equals(after.publishedAt())
                        && w.id().toString().compareTo(after.workRef().toString()) < 0)
        .limit(limit)
        .toList();
  }
}
