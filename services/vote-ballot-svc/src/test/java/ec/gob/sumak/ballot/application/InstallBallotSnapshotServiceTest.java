package ec.gob.sumak.ballot.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.ballot.application.port.IdempotencyEntry;
import ec.gob.sumak.ballot.application.port.IdempotencyStore;
import ec.gob.sumak.ballot.application.port.SnapshotRepository;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import ec.gob.sumak.ballot.domain.InvalidSnapshotException;
import ec.gob.sumak.ballot.domain.SnapshotState;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

public class InstallBallotSnapshotServiceTest {
  private static final Instant OPENS = Instant.parse("2027-02-01T12:00:00Z");
  private static final Instant CLOSES = Instant.parse("2027-02-01T20:00:00Z");
  private final FakeSnapshots snapshots = new FakeSnapshots();
  private final FakeIdempotency idempotency = new FakeIdempotency();
  private final InstallBallotSnapshotService service =
      new InstallBallotSnapshotService(snapshots, idempotency, new DirectUnitOfWork());
  private final UUID process = UUID.randomUUID();
  private final List<BallotOptionSnapshot> options =
      List.of(
          new BallotOptionSnapshot(UUID.randomUUID(), null),
          new BallotOptionSnapshot(UUID.randomUUID(), null));

  private InstallBallotSnapshotCommand command(UUID commandId, String hash) {
    return new InstallBallotSnapshotCommand(
        commandId,
        process,
        "rule-1",
        "proto-1",
        new byte[] {1},
        hash,
        new byte[] {2},
        OPENS,
        CLOSES,
        options);
  }

  @Test
  void firstInstallStoresAReadySnapshot() {
    var receipt = service.install(command(UUID.randomUUID(), "a".repeat(64)));
    assertThat(receipt.accepted()).isTrue();
    assertThat(receipt.state()).isEqualTo(SnapshotState.READY);
    assertThat(receipt.snapshotHash()).isEqualTo("a".repeat(64));
    assertThat(snapshots.stored).containsKey(process);
  }

  @Test
  void replayOfTheSameCommandReturnsTheSameAnswerWithoutAWrite() {
    var id = UUID.randomUUID();
    service.install(command(id, "a".repeat(64)));
    int writes = snapshots.writes;
    var again = service.install(command(id, "a".repeat(64)));
    assertThat(again.accepted()).isTrue();
    assertThat(snapshots.writes).isEqualTo(writes);
  }

  @Test
  void sameProcessAndHashWithANewCommandIsIdempotent() {
    service.install(command(UUID.randomUUID(), "a".repeat(64)));
    var again = service.install(command(UUID.randomUUID(), "a".repeat(64)));
    assertThat(again.accepted()).isTrue();
    assertThat(snapshots.stored).hasSize(1);
  }

  @Test
  void sameProcessWithAnotherHashIsAConflict() {
    service.install(command(UUID.randomUUID(), "a".repeat(64)));
    assertThatThrownBy(() -> service.install(command(UUID.randomUUID(), "b".repeat(64))))
        .isInstanceOf(SnapshotConflictException.class);
    assertThat(snapshots.stored.get(process).snapshotHash()).isEqualTo("a".repeat(64));
  }

  @Test
  void sameCommandWithOtherContentIsAnIdempotencyConflict() {
    var id = UUID.randomUUID();
    service.install(command(id, "a".repeat(64)));
    assertThatThrownBy(() -> service.install(command(id, "b".repeat(64))))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void invalidSnapshotIsRejectedAndNothingIsStored() {
    assertThatThrownBy(() -> service.install(command(UUID.randomUUID(), "short")))
        .isInstanceOf(InvalidSnapshotException.class);
    assertThat(snapshots.stored).isEmpty();
    assertThat(idempotency.entries).isEmpty();
  }

  @Test
  void aFailedInstallLeavesNoIdempotencyEntry() {
    service.install(command(UUID.randomUUID(), "a".repeat(64)));
    var failing = UUID.randomUUID();
    assertThatThrownBy(() -> service.install(command(failing, "b".repeat(64))))
        .isInstanceOf(SnapshotConflictException.class);
    assertThat(idempotency.entries.keySet()).noneMatch(key -> key.contains(failing.toString()));
  }

  /** Runs inline and undoes the idempotency entries when the work throws, like a rollback. */
  private final class DirectUnitOfWork implements UnitOfWork {
    @Override
    public <T> T execute(Supplier<T> work) {
      var before = new HashMap<>(idempotency.entries);
      try {
        return work.get();
      } catch (RuntimeException failure) {
        idempotency.entries.clear();
        idempotency.entries.putAll(before);
        throw failure;
      }
    }
  }

  public static final class FakeSnapshots implements SnapshotRepository {
    public final Map<UUID, BallotProcessSnapshot> stored = new HashMap<>();
    int writes;

    @Override
    public Optional<BallotProcessSnapshot> find(UUID processId) {
      return Optional.ofNullable(stored.get(processId));
    }

    @Override
    public boolean addIfAbsent(BallotProcessSnapshot snapshot) {
      writes++;
      return stored.putIfAbsent(snapshot.processId(), snapshot) == null;
    }

    @Override
    public Optional<BallotProcessSnapshot> findForUpdate(UUID processId) {
      return find(processId);
    }

    @Override
    public void markSealed(BallotProcessSnapshot sealed) {
      stored.put(sealed.processId(), sealed);
    }
  }

  public static final class FakeIdempotency implements IdempotencyStore {
    final Map<String, IdempotencyEntry> entries = new HashMap<>();

    @Override
    public Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId) {
      return Optional.ofNullable(entries.get(scopeKey + operation + commandId));
    }

    @Override
    public boolean register(IdempotencyEntry entry) {
      return entries.putIfAbsent(entry.scopeKey() + entry.operation() + entry.commandId(), entry)
          == null;
    }
  }
}
