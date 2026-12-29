package ec.gob.sumak.votetally.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Tally run of one sealed set. Immutable: each transition returns the next version. Allowed:
 * PENDING to RUNNING to VERIFIED to PUBLISHED, and RUNNING to FAILED. Unique by (process_ref,
 * seal_version, algorithm_version). It holds no ballot and no voter data.
 */
public final class TallyRun {
  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern ALGORITHM = Pattern.compile("[A-Za-z0-9._-]{1,40}");
  private static final Pattern ERROR_CODE = Pattern.compile("[A-Z0-9_]{1,60}");

  private final UUID id;
  private final UUID processRef;
  private final int sealVersion;
  private final String inputSetHash;
  private final TallyStatus status;
  private final Instant startedAt;
  private final Instant completedAt;
  private final long ballotCount;
  private final String algorithmVersion;
  private final String errorCode;
  private final Instant createdAt;
  private final Instant updatedAt;
  private final long rowVersion;

  private TallyRun(
      UUID id,
      UUID processRef,
      int sealVersion,
      String inputSetHash,
      TallyStatus status,
      Instant startedAt,
      Instant completedAt,
      long ballotCount,
      String algorithmVersion,
      String errorCode,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    this.id = Objects.requireNonNull(id, "id");
    this.processRef = Objects.requireNonNull(processRef, "processRef");
    if (sealVersion < 1) {
      throw new IllegalArgumentException("sealVersion must be at least 1");
    }
    this.sealVersion = sealVersion;
    if (inputSetHash == null || !SHA256_HEX.matcher(inputSetHash).matches()) {
      throw new IllegalArgumentException(
          "inputSetHash must be 64 lowercase hexadecimal characters");
    }
    this.inputSetHash = inputSetHash;
    this.status = Objects.requireNonNull(status, "status");
    this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
    this.completedAt = completedAt;
    if (ballotCount < 0) {
      throw new IllegalArgumentException("ballotCount must not be negative");
    }
    this.ballotCount = ballotCount;
    if (algorithmVersion == null || !ALGORITHM.matcher(algorithmVersion).matches()) {
      throw new IllegalArgumentException(
          "algorithmVersion must be 1-40 characters of [A-Za-z0-9._-]");
    }
    this.algorithmVersion = algorithmVersion;
    this.errorCode = errorCode;
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    this.rowVersion = rowVersion;
  }

  /** New run in PENDING; {@code started_at} holds the registration instant until it starts. */
  public static TallyRun register(
      UUID id,
      UUID processRef,
      int sealVersion,
      String inputSetHash,
      String algorithmVersion,
      Instant now) {
    return new TallyRun(
        id,
        processRef,
        sealVersion,
        inputSetHash,
        TallyStatus.PENDING,
        now,
        null,
        0,
        algorithmVersion,
        null,
        now,
        now,
        1);
  }

  /** Rebuilds a stored run; the persistence adapter is its only caller. */
  public static TallyRun restore(
      UUID id,
      UUID processRef,
      int sealVersion,
      String inputSetHash,
      TallyStatus status,
      Instant startedAt,
      Instant completedAt,
      long ballotCount,
      String algorithmVersion,
      String errorCode,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    return new TallyRun(
        id,
        processRef,
        sealVersion,
        inputSetHash,
        status,
        startedAt,
        completedAt,
        ballotCount,
        algorithmVersion,
        errorCode,
        createdAt,
        updatedAt,
        rowVersion);
  }

  public TallyRun start(Instant now) {
    require(TallyStatus.PENDING, TallyStatus.RUNNING);
    return next(TallyStatus.RUNNING, now, null, 0, null);
  }

  public TallyRun verified(long verifiedBallotCount, Instant now) {
    require(TallyStatus.RUNNING, TallyStatus.VERIFIED);
    if (verifiedBallotCount < 0) {
      throw new IllegalArgumentException("ballotCount must not be negative");
    }
    return next(TallyStatus.VERIFIED, startedAt, now, verifiedBallotCount, null, now);
  }

  public TallyRun published(Instant now) {
    require(TallyStatus.VERIFIED, TallyStatus.PUBLISHED);
    return next(TallyStatus.PUBLISHED, startedAt, completedAt, ballotCount, null, now);
  }

  public TallyRun failed(String code, Instant now) {
    require(TallyStatus.RUNNING, TallyStatus.FAILED);
    if (code == null || !ERROR_CODE.matcher(code).matches()) {
      throw new IllegalArgumentException("errorCode must be 1-60 characters of [A-Z0-9_]");
    }
    return next(TallyStatus.FAILED, startedAt, now, ballotCount, code, now);
  }

  private void require(TallyStatus expected, TallyStatus target) {
    if (status != expected) {
      throw new InvalidTransitionException(status.name(), target.name());
    }
  }

  private TallyRun next(
      TallyStatus target, Instant started, Instant completed, long count, String code) {
    return next(target, started, completed, count, code, started);
  }

  private TallyRun next(
      TallyStatus target,
      Instant started,
      Instant completed,
      long count,
      String code,
      Instant now) {
    return new TallyRun(
        id,
        processRef,
        sealVersion,
        inputSetHash,
        target,
        started,
        completed,
        count,
        algorithmVersion,
        code,
        createdAt,
        now,
        rowVersion + 1);
  }

  public UUID id() {
    return id;
  }

  public UUID processRef() {
    return processRef;
  }

  public int sealVersion() {
    return sealVersion;
  }

  public String inputSetHash() {
    return inputSetHash;
  }

  public TallyStatus status() {
    return status;
  }

  public Instant startedAt() {
    return startedAt;
  }

  public Optional<Instant> completedAt() {
    return Optional.ofNullable(completedAt);
  }

  public long ballotCount() {
    return ballotCount;
  }

  public String algorithmVersion() {
    return algorithmVersion;
  }

  public Optional<String> errorCode() {
    return Optional.ofNullable(errorCode);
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
    return "TallyRun[" + id + ", " + status + "]";
  }
}
