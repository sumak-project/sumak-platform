package ec.gob.sumak.registry.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Versioned batch of an authorized voter roll. Immutable: every transition returns a new batch with
 * {@code rowVersion} incremented, so the persistence adapter can update conditionally. Counts are
 * set when the batch is validated and obey {@code accepted + rejected <= rowCount}.
 */
public final class RegistryImportBatch {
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
      long rowVersion) {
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
        1);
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
      long rowVersion) {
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
        rowVersion);
  }

  /** RECEIVED -> VALIDATED, recording the row counts. */
  public RegistryImportBatch validated(int rows, int accepted, int rejected, Instant now) {
    requireStatus(BatchStatus.RECEIVED, BatchStatus.VALIDATED);
    checkCounts(rows, accepted, rejected);
    return next(BatchStatus.VALIDATED, rows, accepted, rejected, now);
  }

  /** VALIDATED -> ACTIVE. */
  public RegistryImportBatch activated(Instant now) {
    requireStatus(BatchStatus.VALIDATED, BatchStatus.ACTIVE);
    return next(BatchStatus.ACTIVE, rowCount, acceptedCount, rejectedCount, now);
  }

  /** VALIDATED -> REJECTED. */
  public RegistryImportBatch rejected(Instant now) {
    requireStatus(BatchStatus.VALIDATED, BatchStatus.REJECTED);
    return next(BatchStatus.REJECTED, rowCount, acceptedCount, rejectedCount, now);
  }

  private void requireStatus(BatchStatus expected, BatchStatus target) {
    if (status != expected) {
      throw new InvalidTransitionException(status.name(), target.name());
    }
  }

  private RegistryImportBatch next(
      BatchStatus target, int rows, int accepted, int rejected, Instant now) {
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
        rowVersion + 1);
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
