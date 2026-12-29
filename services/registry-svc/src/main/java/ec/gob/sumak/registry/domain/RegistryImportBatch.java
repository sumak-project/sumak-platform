package ec.gob.sumak.registry.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Versioned batch of an authorized voter roll. Immutable: every transition returns a new batch with
 * {@code rowVersion} incremented, so the persistence adapter can update conditionally. Counts are
 * set when the batch is validated and obey {@code accepted + rejected <= rowCount}.
 *
 * <p>A worker takes a batch with {@link #claim}: a lease (worker id and expiry) that only exists
 * while the batch is RECEIVED, so a crashed worker loses it when the lease expires. {@code
 * attempts} counts claims. A rejected batch carries a short upper-case reason code, never row data.
 */
public final class RegistryImportBatch {
  private static final Pattern REASON_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,39}");

  private final UUID id;
  private final String sourceSystem;
  private final String externalKey;
  private final UUID objectRef;
  private final String digest;
  private final LocalDate effectiveDate;
  private final int rowCount;
  private final int acceptedCount;
  private final int rejectedCount;
  private final BatchStatus status;
  private final Instant createdAt;
  private final Instant updatedAt;
  private final long rowVersion;
  private final String claimedBy;
  private final Instant leaseUntil;
  private final int attempts;
  private final String rejectReason;

  @SuppressWarnings("java:S107") // one parameter per stored column
  private RegistryImportBatch(
      UUID id,
      String sourceSystem,
      String externalKey,
      UUID objectRef,
      String digest,
      LocalDate effectiveDate,
      int rowCount,
      int acceptedCount,
      int rejectedCount,
      BatchStatus status,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      String claimedBy,
      Instant leaseUntil,
      int attempts,
      String rejectReason) {
    this.id = Objects.requireNonNull(id, "id");
    this.sourceSystem = Checks.text(sourceSystem, "sourceSystem", 80);
    this.externalKey = Checks.text(externalKey, "externalKey", 120);
    this.objectRef = Objects.requireNonNull(objectRef, "objectRef");
    this.digest = Checks.hex64(digest, "digest");
    this.effectiveDate = Objects.requireNonNull(effectiveDate, "effectiveDate");
    checkCounts(rowCount, acceptedCount, rejectedCount);
    this.rowCount = rowCount;
    this.acceptedCount = acceptedCount;
    this.rejectedCount = rejectedCount;
    this.status = Objects.requireNonNull(status, "status");
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    if (rowVersion < 1) {
      throw new InvalidRegistryDataException("rowVersion must be positive");
    }
    this.rowVersion = rowVersion;
    if ((claimedBy == null) != (leaseUntil == null)) {
      throw new InvalidRegistryDataException("claimedBy and leaseUntil are set together");
    }
    if (claimedBy != null) {
      Checks.text(claimedBy, "claimedBy", 80);
      if (status != BatchStatus.RECEIVED) {
        throw new InvalidRegistryDataException("only a RECEIVED batch can hold a lease");
      }
    }
    if (attempts < 0) {
      throw new InvalidRegistryDataException("attempts must not be negative");
    }
    if ((rejectReason != null) != (status == BatchStatus.REJECTED)) {
      throw new InvalidRegistryDataException("a reason code goes with REJECTED and only with it");
    }
    if (rejectReason != null) {
      checkReason(rejectReason);
    }
    this.claimedBy = claimedBy;
    this.leaseUntil = leaseUntil;
    this.attempts = attempts;
    this.rejectReason = rejectReason;
  }

  /** A new batch in RECEIVED with zero counts. */
  public static RegistryImportBatch receive(
      UUID id,
      String sourceSystem,
      String externalKey,
      UUID objectRef,
      String digest,
      LocalDate effectiveDate,
      Instant now) {
    return new RegistryImportBatch(
        id,
        sourceSystem,
        externalKey,
        objectRef,
        digest,
        effectiveDate,
        0,
        0,
        0,
        BatchStatus.RECEIVED,
        now,
        now,
        1,
        null,
        null,
        0,
        null);
  }

  /** Rebuilds a stored batch; invariants are checked again. */
  @SuppressWarnings("java:S107") // one parameter per stored column
  public static RegistryImportBatch restore(
      UUID id,
      String sourceSystem,
      String externalKey,
      UUID objectRef,
      String digest,
      LocalDate effectiveDate,
      int rowCount,
      int acceptedCount,
      int rejectedCount,
      BatchStatus status,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      String claimedBy,
      Instant leaseUntil,
      int attempts,
      String rejectReason) {
    return new RegistryImportBatch(
        id,
        sourceSystem,
        externalKey,
        objectRef,
        digest,
        effectiveDate,
        rowCount,
        acceptedCount,
        rejectedCount,
        status,
        createdAt,
        updatedAt,
        rowVersion,
        claimedBy,
        leaseUntil,
        attempts,
        rejectReason);
  }

  /**
   * Takes the batch for a worker: only from RECEIVED and only when no lease is active at {@code
   * now} (none, or expired). Counts an attempt.
   */
  public RegistryImportBatch claim(String workerId, Instant now, Duration leaseDuration) {
    Objects.requireNonNull(now, "now");
    Objects.requireNonNull(leaseDuration, "leaseDuration");
    Checks.text(workerId, "workerId", 80);
    if (leaseDuration.isZero() || leaseDuration.isNegative()) {
      throw new InvalidRegistryDataException("leaseDuration must be positive");
    }
    requireStatus(BatchStatus.RECEIVED, "CLAIM");
    if (leaseUntil != null && leaseUntil.isAfter(now)) {
      throw new LeaseHeldException("the batch lease is still active");
    }
    return copy(
        status,
        rowCount,
        acceptedCount,
        rejectedCount,
        now,
        workerId,
        now.plus(leaseDuration),
        attempts + 1,
        null);
  }

  /** Gives the lease back (RECEIVED only, by its holder); the attempt stays counted. */
  public RegistryImportBatch release(String workerId, Instant now) {
    Objects.requireNonNull(now, "now");
    Checks.text(workerId, "workerId", 80);
    requireStatus(BatchStatus.RECEIVED, "RELEASE");
    if (!workerId.equals(claimedBy)) {
      throw new LeaseHeldException("the batch lease is not held by this worker");
    }
    return copy(status, rowCount, acceptedCount, rejectedCount, now, null, null, attempts, null);
  }

  /** RECEIVED -> VALIDATED, recording the row counts and ending the lease. */
  public RegistryImportBatch validated(int rows, int accepted, int rejected, Instant now) {
    requireStatus(BatchStatus.RECEIVED, BatchStatus.VALIDATED.name());
    checkCounts(rows, accepted, rejected);
    return copy(BatchStatus.VALIDATED, rows, accepted, rejected, now, null, null, attempts, null);
  }

  /** VALIDATED -> ACTIVE. */
  public RegistryImportBatch activated(Instant now) {
    requireStatus(BatchStatus.VALIDATED, BatchStatus.ACTIVE.name());
    return copy(
        BatchStatus.ACTIVE,
        rowCount,
        acceptedCount,
        rejectedCount,
        now,
        null,
        null,
        attempts,
        null);
  }

  /** VALIDATED -> REJECTED with a short upper-case reason code (for example COUNT_MISMATCH). */
  public RegistryImportBatch rejected(String reasonCode, Instant now) {
    requireStatus(BatchStatus.VALIDATED, BatchStatus.REJECTED.name());
    checkReason(Objects.requireNonNull(reasonCode, "reasonCode"));
    return copy(
        BatchStatus.REJECTED,
        rowCount,
        acceptedCount,
        rejectedCount,
        now,
        null,
        null,
        attempts,
        reasonCode);
  }

  private void requireStatus(BatchStatus expected, String target) {
    if (status != expected) {
      throw new InvalidTransitionException(status.name(), target);
    }
  }

  private static void checkReason(String reasonCode) {
    if (!REASON_CODE.matcher(reasonCode).matches()) {
      throw new InvalidRegistryDataException("reasonCode must be an upper-case code of 1-40");
    }
  }

  @SuppressWarnings("java:S107") // one argument per changing column
  private RegistryImportBatch copy(
      BatchStatus target,
      int rows,
      int accepted,
      int rejected,
      Instant now,
      String newClaimedBy,
      Instant newLeaseUntil,
      int newAttempts,
      String newRejectReason) {
    return new RegistryImportBatch(
        id,
        sourceSystem,
        externalKey,
        objectRef,
        digest,
        effectiveDate,
        rows,
        accepted,
        rejected,
        target,
        createdAt,
        Objects.requireNonNull(now, "now"),
        rowVersion + 1,
        newClaimedBy,
        newLeaseUntil,
        newAttempts,
        newRejectReason);
  }

  private static void checkCounts(int rows, int accepted, int rejected) {
    if (rows < 0 || accepted < 0 || rejected < 0) {
      throw new InvalidRegistryDataException("counts must not be negative");
    }
    if ((long) accepted + rejected > rows) {
      throw new InvalidRegistryDataException("accepted plus rejected exceeds the row count");
    }
  }

  public UUID id() {
    return id;
  }

  public String sourceSystem() {
    return sourceSystem;
  }

  public String externalKey() {
    return externalKey;
  }

  public UUID objectRef() {
    return objectRef;
  }

  public String digest() {
    return digest;
  }

  public LocalDate effectiveDate() {
    return effectiveDate;
  }

  public int rowCount() {
    return rowCount;
  }

  public int acceptedCount() {
    return acceptedCount;
  }

  public int rejectedCount() {
    return rejectedCount;
  }

  public BatchStatus status() {
    return status;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public long rowVersion() {
    return rowVersion;
  }

  /** Worker holding the lease; the id is a technical name, never logged with row data. */
  public Optional<String> claimedBy() {
    return Optional.ofNullable(claimedBy);
  }

  public Optional<Instant> leaseUntil() {
    return Optional.ofNullable(leaseUntil);
  }

  public int attempts() {
    return attempts;
  }

  public Optional<String> rejectReason() {
    return Optional.ofNullable(rejectReason);
  }

  @Override
  public String toString() {
    return "RegistryImportBatch[id="
        + id
        + ", status="
        + status
        + ", rowVersion="
        + rowVersion
        + "]";
  }
}
