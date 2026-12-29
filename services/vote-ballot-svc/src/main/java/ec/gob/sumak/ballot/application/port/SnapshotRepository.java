package ec.gob.sumak.ballot.application.port;

import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import java.util.Optional;
import java.util.UUID;

/** Storage of installed snapshots. Snapshots are immutable: there is no update. */
public interface SnapshotRepository {
  Optional<BallotProcessSnapshot> find(UUID processId);

  /** Stores the snapshot with its options; false when the process already has one. */
  boolean addIfAbsent(BallotProcessSnapshot snapshot);
}
