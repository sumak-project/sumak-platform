package ec.gob.sumak.registry.application;

import ec.gob.sumak.registry.domain.EligibilityDecision;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * The minimal answer. {@code validationRef} is empty when the answer was PENDING and nothing could
 * be stored; {@code expiresAt} is present only for ALLOW.
 */
public record EligibilityResult(
    EligibilityDecision decision, Optional<UUID> validationRef, Optional<Instant> expiresAt) {}
