package ec.gob.sumak.ballot.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeIdempotency;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeSnapshots;
import ec.gob.sumak.ballot.application.port.BallotEvent;
import ec.gob.sumak.ballot.application.port.BallotSetReader;
import ec.gob.sumak.ballot.application.port.EventOutbox;
import ec.gob.sumak.ballot.application.port.SealRepository;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import ec.gob.sumak.ballot.domain.BallotSeal;
import ec.gob.sumak.ballot.domain.BallotSetNotClosedException;
import ec.gob.sumak.ballot.domain.InvalidSnapshotException;
import ec.gob.sumak.ballot.domain.SnapshotState;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

public class SealBallotSetServiceTest {
  private static final Instant OPENS = Instant.parse("2027-02-01T12:00:00Z");
  private static final Instant CLOSES = Instant.parse("2027-02-01T20:00:00Z");
  private static final String HASH = "a".repeat(64);

  private final FakeSnapshots snapshots = new FakeSnapshots();
  private final FakeIdempotency idempotency = new FakeIdempotency();
  private final FakeSeals seals = new FakeSeals();
  private final FakeOutbox outbox = new FakeOutbox();
  private final FakeBallots ballots = new FakeBallots();
  private final UUID process = UUID.randomUUID();
  private Instant now = CLOSES.plusSeconds(1);

  private final SealBallotSetService service =
      new SealBallotSetService(
          snapshots,
          seals,
          ballots,
          outbox,
          idempotency,
          new DirectUnitOfWork(),
          new Clock() {
            @Override
            public java.time.ZoneId getZone() {
              return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
              return this;
            }

            @Override
            public Instant instant() {
              return now;
            }
          });

  private void install() {
    snapshots.addIfAbsent(
        BallotProcessSnapshot.install(
            process,
            "rule-1",
            "proto-1",
            new byte[] {1},
            HASH,
            new byte[] {2},
            OPENS,
            CLOSES,
            List.of(new BallotOptionSnapshot(UUID.randomUUID(), null))));
  }

  private SealBallotSetCommand command(UUID commandId, String hash) {
    return new SealBallotSetCommand(commandId, process, hash);
  }

  @Test
  void sealingAfterTheDeadlineReturnsVersionManifestAndCount() {
    install();
    ballots.digests.add(new byte[] {1});
    ballots.digests.add(new byte[] {2});
    var receipt = service.seal(command(UUID.randomUUID(), HASH));
    assertThat(receipt.sealVersion()).isEqualTo(1);
    assertThat(receipt.count()).isEqualTo(2);
    assertThat(receipt.manifestHash()).matches("[0-9a-f]{64}");
    assertThat(receipt.state()).isEqualTo(SnapshotState.SEALED);
    assertThat(snapshots.stored.get(process).state()).isEqualTo(SnapshotState.SEALED);
    assertThat(seals.stored).containsKey(process);
  }

  @Test
  void anEmptySetCanBeSealedWithCountZero() {
    install();
    var receipt = service.seal(command(UUID.randomUUID(), HASH));
    assertThat(receipt.count()).isZero();
    assertThat(receipt.manifestHash()).matches("[0-9a-f]{64}");
  }

  @Test
  void theManifestIsDeterministicAndDependsOnTheBallotSet() {
    install();
    ballots.digests.add(new byte[] {1});
    var first = service.seal(command(UUID.randomUUID(), HASH)).manifestHash();
    var other = new ManifestDigest(process);
    other.add(new byte[] {1});
    assertThat(other.finish().hash()).isEqualTo(first);
    var different = new ManifestDigest(process);
    different.add(new byte[] {2});
    assertThat(different.finish().hash()).isNotEqualTo(first);
    assertThat(new ManifestDigest(UUID.randomUUID()).finish().hash())
        .isNotEqualTo(new ManifestDigest(process).finish().hash());
  }

  @Test
  void sealingBeforeTheDeadlineIsRejectedAndNothingChanges() {
    install();
    now = CLOSES.minusSeconds(1);
    var id = UUID.randomUUID();
    assertThatThrownBy(() -> service.seal(command(id, HASH)))
        .isInstanceOf(BallotSetNotClosedException.class);
    assertThat(snapshots.stored.get(process).state()).isEqualTo(SnapshotState.READY);
    assertThat(seals.stored).isEmpty();
    assertThat(outbox.events).isEmpty();
    assertThat(idempotency.entries).isEmpty();
  }

  @Test
  void retryWithTheSameCommandReturnsTheSameAnswerWithoutAnotherWrite() {
    install();
    var id = UUID.randomUUID();
    var first = service.seal(command(id, HASH));
    var again = service.seal(command(id, HASH));
    assertThat(again).isEqualTo(first);
    assertThat(seals.writes).isEqualTo(1);
    assertThat(outbox.events).hasSize(1);
  }

  @Test
  void aNewCommandForAnAlreadySealedProcessReturnsTheStoredSeal() {
    install();
    var first = service.seal(command(UUID.randomUUID(), HASH));
    ballots.digests.add(new byte[] {9});
    var again = service.seal(command(UUID.randomUUID(), HASH));
    assertThat(again).isEqualTo(first);
    assertThat(seals.writes).isEqualTo(1);
    assertThat(outbox.events).hasSize(1);
  }

  @Test
  void sameCommandWithOtherContentIsAnIdempotencyConflict() {
    install();
    var id = UUID.randomUUID();
    service.seal(command(id, HASH));
    assertThatThrownBy(() -> service.seal(command(id, "b".repeat(64))))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void unknownProcessIsNotFound() {
    assertThatThrownBy(() -> service.seal(command(UUID.randomUUID(), HASH)))
        .isInstanceOf(ProcessNotFoundException.class);
    assertThat(idempotency.entries).isEmpty();
  }

  @Test
  void aDifferentSnapshotHashIsASnapshotConflictEvenWhenSealed() {
    install();
    assertThatThrownBy(() -> service.seal(command(UUID.randomUUID(), "b".repeat(64))))
        .isInstanceOf(SnapshotConflictException.class);
    service.seal(command(UUID.randomUUID(), HASH));
    assertThatThrownBy(() -> service.seal(command(UUID.randomUUID(), "b".repeat(64))))
        .isInstanceOf(SnapshotConflictException.class);
  }

  @Test
  void malformedCommandIsRejectedBeforeAnyRead() {
    assertThatThrownBy(() -> service.seal(command(UUID.randomUUID(), "short")))
        .isInstanceOf(InvalidSnapshotException.class);
    assertThatThrownBy(() -> new SealBallotSetCommand(null, process, HASH))
        .isInstanceOf(NullPointerException.class);
    assertThat(snapshots.writes).isZero();
  }

  @Test
  void sealEmitsOneAggregateOnlyEventWithoutBallotData() {
    install();
    ballots.digests.add(
        new byte[] {
          (byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0x5A, 0x17, (byte) 0xD0, 0x0D
        });
    var receipt = service.seal(command(UUID.randomUUID(), HASH));
    var event = outbox.events.get(0);
    assertThat(event.eventType()).isEqualTo("BallotSetSealed");
    assertThat(event.aggregateRef()).isEqualTo(process);
    assertThat(event.aggregateVersion()).isEqualTo(1);
    assertThat(event.payload())
        .contains("\"processRef\":\"" + process + "\"")
        .contains("\"sealVersion\":1")
        .contains("\"manifestHash\":\"" + receipt.manifestHash() + "\"")
        .contains("\"ballotCount\":1")
        .doesNotContain("digest")
        .doesNotContain("cafebabe5a17d00d");
  }

  @Test
  void aFailureWhileWritingTheEventRollsBackTheSeal() {
    install();
    outbox.failNext = true;
    assertThatThrownBy(() -> service.seal(command(UUID.randomUUID(), HASH)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(snapshots.stored.get(process).state()).isEqualTo(SnapshotState.READY);
    assertThat(seals.stored).isEmpty();
  }

  /** Runs inline and undoes every fake when the work throws, like a rollback. */
  private final class DirectUnitOfWork implements UnitOfWork {
    @Override
    public <T> T execute(Supplier<T> work) {
      var idem = new HashMap<>(idempotency.entries);
      var snaps = new HashMap<>(snapshots.stored);
      var sealed = new HashMap<>(seals.stored);
      var events = new ArrayList<>(outbox.events);
      try {
        return work.get();
      } catch (RuntimeException failure) {
        idempotency.entries.clear();
        idempotency.entries.putAll(idem);
        snapshots.stored.clear();
        snapshots.stored.putAll(snaps);
        seals.stored.clear();
        seals.stored.putAll(sealed);
        outbox.events.clear();
        outbox.events.addAll(events);
        throw failure;
      }
    }
  }

  public static final class FakeSeals implements SealRepository {
    public final Map<UUID, BallotSeal> stored = new HashMap<>();
    int writes;

    @Override
    public Optional<BallotSeal> find(UUID processId) {
      return Optional.ofNullable(stored.get(processId));
    }

    @Override
    public void add(BallotSeal seal) {
      writes++;
      stored.put(seal.processId(), seal);
    }
  }

  public static final class FakeOutbox implements EventOutbox {
    public final List<BallotEvent> events = new ArrayList<>();
    boolean failNext;

    @Override
    public void add(BallotEvent event) {
      if (failNext) {
        failNext = false;
        throw new IllegalStateException("outbox failure");
      }
      events.add(event);
    }
  }

  public static final class FakeBallots implements BallotSetReader {
    public final List<byte[]> digests = new ArrayList<>();

    @Override
    public void forEachDigest(UUID processId, Consumer<byte[]> sink) {
      digests.forEach(sink);
    }
  }
}
