package ec.gob.sumak.voteeligibility.application.port;

import ec.gob.sumak.voteeligibility.domain.VoteProcess;

/**
 * Builds the snapshot of a process to install in the urna. The result must be deterministic for the
 * same process, so a retried opening installs the same hash.
 */
public interface EligibilitySnapshotBuilder {
  EligibilitySnapshot build(VoteProcess process);
}
