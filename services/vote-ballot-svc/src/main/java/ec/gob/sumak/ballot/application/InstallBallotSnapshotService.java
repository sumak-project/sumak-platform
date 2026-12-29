package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.application.port.IdempotencyEntry;
import ec.gob.sumak.ballot.application.port.IdempotencyStore;
import ec.gob.sumak.ballot.application.port.SnapshotRepository;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of the urna install ingress. Idempotent by command id (same id and content replays
 * the answer, other content is a conflict) and by process (same hash is accepted again, another
 * hash is a conflict). Snapshot, options and idempotency entry commit in one transaction. No event
 * is emitted: the contract defines none for install. Key and signature are stored, never verified
 * or logged here (protocol review pending).
 */
public final class InstallBallotSnapshotService {
  static final String OPERATION = "InstallBallotSnapshot";
  private static final String SCOPE = "ballot-install";
  private static final Logger LOG = LoggerFactory.getLogger(InstallBallotSnapshotService.class);

  private final SnapshotRepository snapshots;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;

  public InstallBallotSnapshotService(
      SnapshotRepository snapshots, IdempotencyStore idempotency, UnitOfWork unitOfWork) {
    this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
    this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
    this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
  }

  public InstallReceipt install(InstallBallotSnapshotCommand command) {
    // Domain validation first: nothing is stored for a malformed request.
    var snapshot =
        BallotProcessSnapshot.install(
            command.processId(),
            command.ruleVersion(),
            command.protocolVersion(),
            command.publicKey(),
            command.snapshotHash(),
            command.signature(),
            command.opensAt(),
            command.closesAt(),
            command.options());
    var digest = Digests.of(canonical(command));
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command.commandId());
    }
    return unitOfWork.execute(() -> create(command.commandId(), snapshot, digest));
  }

  private InstallReceipt create(UUID commandId, BallotProcessSnapshot snapshot, String digest) {
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, commandId, digest, snapshot.processId()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, commandId)
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, commandId);
    }
    if (snapshots.addIfAbsent(snapshot)) {
      LOG.atInfo()
          .addKeyValue("operation", "install_ballot_snapshot")
          .log("snapshot installed for process {}", snapshot.processId());
      return receipt(snapshot);
    }
    var existing = snapshots.find(snapshot.processId()).orElseThrow(SnapshotConflictException::new);
    if (!existing.hasSameHashAs(snapshot.snapshotHash())) {
      LOG.atWarn()
          .addKeyValue("operation", "install_ballot_snapshot")
          .addKeyValue("error_code", "SNAPSHOT_CONFLICT")
          .log("process {} already has another snapshot", snapshot.processId());
      throw new SnapshotConflictException();
    }
    LOG.atInfo()
        .addKeyValue("operation", "install_ballot_snapshot")
        .log("snapshot of process {} already installed, accepted again", snapshot.processId());
    return receipt(existing);
  }

  private InstallReceipt replay(IdempotencyEntry entry, String digest, UUID commandId) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "install_ballot_snapshot")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", commandId);
      throw new IdempotencyConflictException();
    }
    var stored = snapshots.find(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "install_ballot_snapshot")
        .log("command {} replayed for process {}", commandId, stored.processId());
    return receipt(stored);
  }

  private static InstallReceipt receipt(BallotProcessSnapshot snapshot) {
    return new InstallReceipt(true, snapshot.snapshotHash(), snapshot.state());
  }

  private static String canonical(InstallBallotSnapshotCommand command) {
    var options =
        command.options() == null
            ? ""
            : command.options().stream()
                .sorted(Comparator.comparing(BallotOptionSnapshot::optionRef))
                .map(option -> option.optionRef() + ":" + option.territoryRef())
                .collect(Collectors.joining(","));
    var hex = HexFormat.of();
    return String.join(
        "|",
        String.valueOf(command.processId()),
        String.valueOf(command.ruleVersion()),
        String.valueOf(command.protocolVersion()),
        command.publicKey() == null ? "" : hex.formatHex(command.publicKey()),
        String.valueOf(command.snapshotHash()),
        command.signature() == null ? "" : hex.formatHex(command.signature()),
        String.valueOf(command.opensAt()),
        String.valueOf(command.closesAt()),
        options);
  }
}
