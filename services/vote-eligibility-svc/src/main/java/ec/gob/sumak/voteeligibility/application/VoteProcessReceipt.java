package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.util.UUID;

/** Outcome of a creation: the process, its status and its row version. */
public record VoteProcessReceipt(UUID processId, VoteProcessStatus status, long rowVersion) {}
