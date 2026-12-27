package ec.gob.sumak.config.adapter.out;

import java.time.Duration;

/**
 * Tuning of one outbound dependency; every value comes from properties with safe defaults (never a
 * per-environment constant). {@code attempts} and {@code retryDelay} apply only to idempotent
 * operations.
 */
record ResilienceSettings(
    Duration timeout,
    int attempts,
    Duration retryDelay,
    int failureThreshold,
    Duration openDuration) {}
