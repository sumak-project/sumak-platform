package ec.gob.sumak.voteeligibility.adapter.out;

import java.time.Duration;

/** Bounds of the InstallBallotSnapshot pipeline: per-attempt timeout, retry and circuit breaker. */
record BallotResilienceSettings(
    Duration timeout,
    int attempts,
    Duration retryDelay,
    int failureThreshold,
    Duration openDuration) {}
