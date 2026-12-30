package ec.gob.sumak.voteeligibility.domain;

/**
 * Lifecycle of a vote process. Only DRAFT is created and enforced in slice 1; opening and closing
 * (and the transitions between them) arrive with the next slice.
 */
public enum VoteProcessStatus {
  DRAFT,
  OPEN,
  CLOSED
}
