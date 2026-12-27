package ec.gob.sumak.budget.application.port;

import java.time.Instant;
import java.util.UUID;

/** The {@code FundsRejected} fact (docs 11_Contratos/01), keyed by {@code requestRef}. */
public record FundsRejected(
    UUID eventId,
    Instant occurredAt,
    UUID requestRef,
    String sourceKind,
    UUID sourceRef,
    String reasonCode,
    long version) {}
