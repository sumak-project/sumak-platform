package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.util.UUID;

/** Outcome of an opening: the process, its status, row version and installed snapshot hash. */
public record OpenVoteProcessReceipt(
    UUID processId, VoteProcessStatus status, long rowVersion, String snapshotHash) {}
