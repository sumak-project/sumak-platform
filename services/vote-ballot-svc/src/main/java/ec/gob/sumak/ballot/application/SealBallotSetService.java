package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.application.port.BallotSetReader;
import ec.gob.sumak.ballot.application.port.EventOutbox;
import ec.gob.sumak.ballot.application.port.IdempotencyEntry;
import ec.gob.sumak.ballot.application.port.IdempotencyStore;
import ec.gob.sumak.ballot.application.port.SealRepository;
import ec.gob.sumak.ballot.application.port.SnapshotRepository;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import ec.gob.sumak.ballot.domain.BallotSeal;
import ec.gob.sumak.ballot.domain.InvalidSnapshotException;
import ec.gob.sumak.ballot.domain.SnapshotState;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of the seal. The server clock decides the deadline. Idempotent by command id (same
 * id and content replays, other content is a conflict) and by process (a sealed process returns its
 * stored seal). The process row is locked for update, so a concurrent sealer or installer waits and
 * then sees SEALED. Process state, seal row, outbox event and idempotency entry commit together; a
 * rejected seal leaves nothing. Logs stay at process level: no ballot commitment, key or hash.
 */
public final class SealBallotSetService {
  static final String OPERATION = "SealBallotSet";
  private static final String SCOPE = "ballot-seal";
  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");
  private static final Logger LOG = LoggerFactory.getLogger(SealBallotSetService.class);

  private final SnapshotRepository snapshots;
  private final SealRepository seals;
  private final BallotSetReader ballots;
  private final EventOutbox outbox;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public SealBallotSetService(
      SnapshotRepository snapshots,
      SealRepository seals,
      BallotSetReader ballots,
      EventOutbox outbox,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      Clock clock) {
    this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
    this.seals = Objects.requireNonNull(seals, "seals");
    this.ballots = Objects.requireNonNull(ballots, "ballots");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
    this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public SealReceipt seal(SealBallotSetCommand command) {
    if (!SHA256_HEX.matcher(command.snapshotHash()).matches()) {
      throw new InvalidSnapshotException("snapshot hash must be 64 lowercase hex characters");
    }
    var digest = Digests.of(command.processId() + "|" + command.snapshotHash());
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command);
    }
    return unitOfWork.execute(() -> sealOnce(command, digest));
  }

  private SealReceipt sealOnce(SealBallotSetCommand command, String digest) {
    var registered =
        idempotency.register(
            new IdempotencyEntry(
                SCOPE, OPERATION, command.commandId(), digest, command.processId()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.commandId())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command);
    }
    // Local lock: the row stays locked until this transaction ends.
    var snapshot =
        snapshots.findForUpdate(command.processId()).orElseThrow(ProcessNotFoundException::new);
    if (!snapshot.hasSameHashAs(command.snapshotHash())) {
      LOG.atWarn()
          .addKeyValue("operation", "seal_ballot_set")
          .addKeyValue("error_code", "SNAPSHOT_CONFLICT")
          .log("seal of process {} refused: another snapshot is installed", snapshot.processId());
      throw new SnapshotConflictException();
    }
    if (snapshot.state() == SnapshotState.SEALED) {
      LOG.atInfo()
          .addKeyValue("operation", "seal_ballot_set")
          .log("process {} already sealed, stored seal returned", snapshot.processId());
      return receipt(storedSeal(snapshot.processId()), snapshot.state());
    }
    var now = clock.instant();
    BallotProcessSnapshot sealed;
    try {
      sealed = snapshot.seal(now);
    } catch (RuntimeException refused) {
      LOG.atWarn()
          .addKeyValue("operation", "seal_ballot_set")
          .addKeyValue("error_code", "BALLOT_SET_NOT_CLOSED")
          .log("seal of process {} refused before its deadline", snapshot.processId());
      throw refused;
    }
    var manifest = new ManifestDigest(snapshot.processId());
    ballots.forEachDigest(snapshot.processId(), manifest::add);
    var result = manifest.finish();
    var seal =
        new BallotSeal(
            snapshot.processId(),
            sealed.sealedVersion(),
            result.hash(),
            result.count(),
            new byte[0],
            now);
    seals.add(seal);
    snapshots.markSealed(sealed);
    outbox.add(
        BallotSetSealedEvent.of(
            UUID.randomUUID(),
            snapshot.processId(),
            seal.sealVersion(),
            seal.manifestHash(),
            seal.ballotCount(),
            now));
    LOG.atInfo()
        .addKeyValue("operation", "seal_ballot_set")
        .log(
            "process {} sealed at version {} with {} ballots",
            snapshot.processId(),
            seal.sealVersion(),
            seal.ballotCount());
    return receipt(seal, sealed.state());
  }

  private SealReceipt replay(IdempotencyEntry entry, String digest, SealBallotSetCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "seal_ballot_set")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", command.commandId());
      throw new IdempotencyConflictException();
    }
    var stored = seals.find(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "seal_ballot_set")
        .log("command {} replayed for process {}", command.commandId(), stored.processId());
    return receipt(stored, SnapshotState.SEALED);
  }

  private BallotSeal storedSeal(UUID processId) {
    return seals.find(processId).orElseThrow(SnapshotConflictException::new);
  }

  private static SealReceipt receipt(BallotSeal seal, SnapshotState state) {
    return new SealReceipt(seal.sealVersion(), seal.manifestHash(), seal.ballotCount(), state);
  }
}
