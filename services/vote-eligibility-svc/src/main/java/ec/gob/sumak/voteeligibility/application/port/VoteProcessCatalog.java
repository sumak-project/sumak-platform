package ec.gob.sumak.voteeligibility.application.port;

import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read side of the vote processes with their content (owner: vote-eligibility only). */
public interface VoteProcessCatalog {
  /** Processes in the status, or all when empty, newest opening first. */
  List<VoteProcess> list(Optional<VoteProcessStatus> status);

  Optional<VoteProcess> find(UUID id);
}
