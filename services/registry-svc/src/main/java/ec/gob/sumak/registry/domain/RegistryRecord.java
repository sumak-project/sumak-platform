package ec.gob.sumak.registry.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One voter-roll record of a batch. Document and name are stored encrypted and the document is
 * looked up through its HMAC. A valid document does not prove ownership. {@code toString} exposes
 * no personal data.
 */
public final class RegistryRecord {
  private final UUID id;
  private final UUID batchId;
  private final String documentHmac;
  private final byte[] documentCipher;
  private final byte[] nameCipher;
  private final LocalDate birthDate;
  private final UUID parishRef;
  private final RecordStatus status;
  private final LocalDate validFrom;
  private final LocalDate validUntil;
  private final Instant createdAt;
  private final Instant updatedAt;
  private final long rowVersion;

  private RegistryRecord(
      UUID id,
      UUID batchId,
      String documentHmac,
      byte[] documentCipher,
      byte[] nameCipher,
      LocalDate birthDate,
      UUID parishRef,
      RecordStatus status,
      LocalDate validFrom,
      LocalDate validUntil,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    this.id = Objects.requireNonNull(id, "id");
    this.batchId = Objects.requireNonNull(batchId, "batchId");
    this.documentHmac = Checks.hex64(documentHmac, "documentHmac");
    this.documentCipher = Checks.cipher(documentCipher, "documentCipher");
    this.nameCipher = Checks.cipher(nameCipher, "nameCipher");
    this.birthDate = Objects.requireNonNull(birthDate, "birthDate");
    this.parishRef = Objects.requireNonNull(parishRef, "parishRef");
    this.status = Objects.requireNonNull(status, "status");
    this.validFrom = Objects.requireNonNull(validFrom, "validFrom");
    if (validUntil != null && validUntil.isBefore(validFrom)) {
      throw new InvalidRegistryDataException("validUntil must not be before validFrom");
    }
    this.validUntil = validUntil;
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    if (rowVersion < 1) {
      throw new InvalidRegistryDataException("rowVersion must be positive");
    }
    this.rowVersion = rowVersion;
  }

  /** A new ACTIVE record. {@code validUntil} may be null (open window). */
  @SuppressWarnings("java:S107") // one parameter per stored column
  public static RegistryRecord create(
      UUID id,
      UUID batchId,
      String documentHmac,
      byte[] documentCipher,
      byte[] nameCipher,
      LocalDate birthDate,
      UUID parishRef,
      LocalDate validFrom,
      LocalDate validUntil,
      Instant now) {
    return new RegistryRecord(
        id,
        batchId,
        documentHmac,
        documentCipher,
        nameCipher,
        birthDate,
        parishRef,
        RecordStatus.ACTIVE,
        validFrom,
        validUntil,
        now,
        now,
        1);
  }

  /** Rebuilds a stored record; the same invariants apply. */
  @SuppressWarnings("java:S107") // one parameter per stored column
  public static RegistryRecord restore(
      UUID id,
      UUID batchId,
      String documentHmac,
      byte[] documentCipher,
      byte[] nameCipher,
      LocalDate birthDate,
      UUID parishRef,
      RecordStatus status,
      LocalDate validFrom,
      LocalDate validUntil,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    return new RegistryRecord(
        id,
        batchId,
        documentHmac,
        documentCipher,
        nameCipher,
        birthDate,
        parishRef,
        status,
        validFrom,
        validUntil,
        createdAt,
        updatedAt,
        rowVersion);
  }

  /** True when the record is ACTIVE and the date lies in its validity window. */
  public boolean isEligibleOn(LocalDate date) {
    return status == RecordStatus.ACTIVE && isValidOn(date);
  }

  /** True when the date lies in the inclusive validity window. */
  public boolean isValidOn(LocalDate date) {
    Objects.requireNonNull(date, "date");
    return !date.isBefore(validFrom) && (validUntil == null || !date.isAfter(validUntil));
  }

  public UUID id() {
    return id;
  }

  public UUID batchId() {
    return batchId;
  }

  public String documentHmac() {
    return documentHmac;
  }

  public byte[] documentCipher() {
    return documentCipher.clone();
  }

  public byte[] nameCipher() {
    return nameCipher.clone();
  }

  public LocalDate birthDate() {
    return birthDate;
  }

  public UUID parishRef() {
    return parishRef;
  }

  public RecordStatus status() {
    return status;
  }

  public LocalDate validFrom() {
    return validFrom;
  }

  public Optional<LocalDate> validUntil() {
    return Optional.ofNullable(validUntil);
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
    return "RegistryRecord[id=" + id + ", batchId=" + batchId + ", status=" + status + "]";
  }
}
