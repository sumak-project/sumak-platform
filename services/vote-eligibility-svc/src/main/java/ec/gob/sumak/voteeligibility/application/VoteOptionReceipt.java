package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.util.UUID;

/** Outcome of an option change: the process, the option, the process status and row version. */
public record VoteOptionReceipt(
    UUID processId, UUID optionId, VoteProcessStatus status, long rowVersion) {}
