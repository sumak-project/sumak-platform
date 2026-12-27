package ec.gob.sumak.works.application.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The fact the budget reads to reserve funds; the ordering key is {@code certificateRef}. */
public record PaymentVoucherRegistered(
    UUID eventId,
    Instant occurredAt,
    UUID certificateRef,
    UUID workRef,
    UUID lineRef,
    UUID requestRef,
    BigDecimal claimedAmount,
    long version) {}
