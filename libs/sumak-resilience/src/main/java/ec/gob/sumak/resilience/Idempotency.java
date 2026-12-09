package ec.gob.sumak.resilience;

/**
 * Declared by the caller for each operation. Retry is allowed only for {@link #IDEMPOTENT}: a
 * repeated call must have the same effect as one call (reads, PUT-style upserts, calls protected by
 * an idempotency key). Payments, vote casting and similar writes must be {@link #NON_IDEMPOTENT}.
 */
public enum Idempotency {
  IDEMPOTENT,
  NON_IDEMPOTENT
}
