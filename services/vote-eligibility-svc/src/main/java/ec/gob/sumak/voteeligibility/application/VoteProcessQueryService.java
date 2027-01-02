package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.VoteProcessCatalog;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Query side: lists and reads vote processes with their content. Changes nothing. */
public final class VoteProcessQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(VoteProcessQueryService.class);

  private final VoteProcessCatalog catalog;

  public VoteProcessQueryService(VoteProcessCatalog catalog) {
    this.catalog = catalog;
  }

  public List<VoteProcess> list(Optional<VoteProcessStatus> status) {
    var found = catalog.list(status);
    LOG.atDebug()
        .addKeyValue("operation", "list_vote_processes")
        .log("{} vote processes listed", found.size());
    return found;
  }

  public VoteProcess get(UUID processId) {
    return catalog
        .find(processId)
        .orElseThrow(
            () -> {
              LOG.atWarn()
                  .addKeyValue("operation", "get_vote_process")
                  .addKeyValue("error_code", "PROCESS_NOT_FOUND")
                  .log("vote process {} not found", processId);
              return new VoteProcessNotFoundException();
            });
  }
}
