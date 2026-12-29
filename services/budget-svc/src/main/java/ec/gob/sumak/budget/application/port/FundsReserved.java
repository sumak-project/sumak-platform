package ec.gob.sumak.budget.application.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The {@code FundsReserved} fact (docs 11_Contratos/01), keyed by {@code requestRef}. */
public record FundsReserved(
    UUID eventId,
    Instant occurredAt,
    UUID requestRef,
    String sourceKind,
    UUID sourceRef,
    UUID commitmentRef,
    BigDecimal amount,
    long version) {}
