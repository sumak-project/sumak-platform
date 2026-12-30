package ec.gob.sumak.ballot.application.port;

import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage of installed snapshots. Snapshot content is immutable; only the life-cycle state
 * advances.
 */
public interface SnapshotRepository {
  Optional<BallotProcessSnapshot> find(UUID processId);

  /** Stores the snapshot with its options; false when the process already has one. */
  boolean addIfAbsent(BallotProcessSnapshot snapshot);

  /**
   * Reads the snapshot taking a row lock held until the transaction ends: the local lock of the
   * seal. Concurrent sealers and ballot inserts wait for it.
   */
  Optional<BallotProcessSnapshot> findForUpdate(UUID processId);

  /** Persists the SEALED state and sealed version of a snapshot (the only state change). */
  void markSealed(BallotProcessSnapshot sealed);
}
