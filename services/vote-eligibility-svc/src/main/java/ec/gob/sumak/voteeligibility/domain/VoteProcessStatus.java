package ec.gob.sumak.voteeligibility.domain;

/**
 * Lifecycle of a vote process. DRAFT is created (SCRUM-397) and opened to OPEN after the urna
 * accepts the snapshot (SCRUM-408). The documented READY state is not modelled: it would only exist
 * between the snapshot acceptance and the same transaction. Closing arrives with a later slice.
 */
public enum VoteProcessStatus {
  DRAFT,
  OPEN,
  CLOSED
}
