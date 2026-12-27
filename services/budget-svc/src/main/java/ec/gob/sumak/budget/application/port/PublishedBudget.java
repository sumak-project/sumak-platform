package ec.gob.sumak.budget.application.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Read model of a published budget version: macro totals only, no line detail. */
public record PublishedBudget(
    UUID budgetVersionRef,
    int year,
    long publicationVersion,
    Instant publishedAt,
    BigDecimal totalCodified,
    BigDecimal totalCommitted,
    BigDecimal totalAccrued,
    long lineCount) {}
