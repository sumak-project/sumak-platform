package ec.gob.sumak.voteeligibility.application.port;

import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the vote process aggregate and its options (owner: vote-eligibility only). */
public interface VoteProcessRepository {
  Optional<VoteProcess> findById(UUID id);

  /** Stores a new process with its options; a duplicate id is a store failure. */
  void add(VoteProcess process);

  /**
   * Stores the changed status, hash and version of a process, only if its stored row version is
   * still {@code expectedRowVersion}. Returns false when it changed meanwhile.
   */
  boolean update(VoteProcess process, long expectedRowVersion);
}
