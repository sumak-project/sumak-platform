package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request to install the snapshot of a process. {@code commandId} is the idempotency key. */
public record InstallBallotSnapshotCommand(
    UUID commandId,
    UUID processId,
    String ruleVersion,
    String protocolVersion,
    byte[] publicKey,
    String snapshotHash,
    byte[] signature,
    Instant opensAt,
    Instant closesAt,
    List<BallotOptionSnapshot> options) {}
