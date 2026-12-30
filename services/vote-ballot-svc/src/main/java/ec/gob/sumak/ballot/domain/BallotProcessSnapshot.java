package ec.gob.sumak.ballot.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Immutable snapshot of a voting process as installed in the urna. The public key, the signature
 * and the snapshot hash are kept exactly as received: this slice does not verify them (signature
 * protocol pending review). No voter identity exists in this aggregate.
 */
public final class BallotProcessSnapshot {
  static final int MAX_VERSION_LENGTH = 40;
  static final int MAX_OPTIONS = 1000;

  /** One final seal per process (docs: UQ process_id). */
  public static final int FINAL_SEAL_VERSION = 1;

  private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

  private final UUID processId;
  private final String ruleVersion;
  private final String protocolVersion;
  private final byte[] publicKey;
  private final String snapshotHash;
  private final byte[] signature;
  private final Instant opensAt;
  private final Instant closesAt;
  private final SnapshotState state;
  private final Integer sealedVersion;
  private final List<BallotOptionSnapshot> options;

  private BallotProcessSnapshot(
      UUID processId,
      String ruleVersion,
      String protocolVersion,
      byte[] publicKey,
      String snapshotHash,
      byte[] signature,
      Instant opensAt,
      Instant closesAt,
      List<BallotOptionSnapshot> options,
      SnapshotState state,
      Integer sealedVersion) {
    this.processId = processId;
    this.ruleVersion = ruleVersion;
    this.protocolVersion = protocolVersion;
    this.publicKey = publicKey.clone();
    this.snapshotHash = snapshotHash;
    this.signature = signature.clone();
    this.opensAt = opensAt;
    this.closesAt = closesAt;
    this.state = state;
    this.sealedVersion = sealedVersion;
    this.options = List.copyOf(options);
  }

  /** Builds a new READY snapshot or fails with {@link InvalidSnapshotException}. */
  public static BallotProcessSnapshot install(
      UUID processId,
      String ruleVersion,
      String protocolVersion,
      byte[] publicKey,
      String snapshotHash,
      byte[] signature,
      Instant opensAt,
      Instant closesAt,
      List<BallotOptionSnapshot> options) {
    require(processId != null, "process id is required");
    requireVersion(ruleVersion, "rule version");
    requireVersion(protocolVersion, "protocol version");
    require(publicKey != null && publicKey.length > 0, "public key is required");
    require(
        snapshotHash != null && SHA256_HEX.matcher(snapshotHash).matches(),
        "snapshot hash must be 64 lowercase hex characters");
    require(signature != null && signature.length > 0, "signature is required");
    require(opensAt != null && closesAt != null, "opens_at and closes_at are required");
    require(closesAt.isAfter(opensAt), "closes_at must be after opens_at");
    require(options != null && !options.isEmpty(), "at least one option is required");
    require(options.size() <= MAX_OPTIONS, "too many options");
    Set<UUID> refs =
        options.stream().map(BallotOptionSnapshot::optionRef).collect(Collectors.toSet());
    require(refs.size() == options.size(), "option references must be unique");
    return new BallotProcessSnapshot(
        processId,
        ruleVersion,
        protocolVersion,
        publicKey,
        snapshotHash,
        signature,
        opensAt,
        closesAt,
        options,
        SnapshotState.READY,
        null);
  }

  /**
   * Rebuilds the stored state of an installed snapshot (persistence adapter). SEALED needs a sealed
   * version and no other state may have one.
   */
  public static BallotProcessSnapshot restore(
      BallotProcessSnapshot installed, SnapshotState state, Integer sealedVersion) {
    require(installed != null && state != null, "snapshot and state are required");
    require(
        (state == SnapshotState.SEALED) == (sealedVersion != null),
        "only a sealed snapshot has a sealed version");
    require(sealedVersion == null || sealedVersion > 0, "sealed version must be positive");
    return new BallotProcessSnapshot(
        installed.processId,
        installed.ruleVersion,
        installed.protocolVersion,
        installed.publicKey,
        installed.snapshotHash,
        installed.signature,
        installed.opensAt,
        installed.closesAt,
        installed.options,
        state,
        sealedVersion);
  }

  /**
   * Seals the set: allowed at or after the deadline, once. The caller supplies the server instant;
   * a sealed snapshot never changes state again (no reopen).
   */
  public BallotProcessSnapshot seal(Instant now) {
    Objects.requireNonNull(now, "now");
    if (state == SnapshotState.SEALED) {
      throw new BallotSetSealedException();
    }
    if (now.isBefore(closesAt)) {
      throw new BallotSetNotClosedException();
    }
    return restore(this, SnapshotState.SEALED, FINAL_SEAL_VERSION);
  }

  private static void requireVersion(String value, String name) {
    require(
        value != null && !value.isBlank() && value.length() <= MAX_VERSION_LENGTH,
        name + " is required and at most " + MAX_VERSION_LENGTH + " characters");
  }

  private static void require(boolean condition, String rule) {
    if (!condition) {
      throw new InvalidSnapshotException(rule);
    }
  }

  /** The same hash means the same snapshot; this is the idempotency rule of the process. */
  public boolean hasSameHashAs(String otherHash) {
    return snapshotHash.equals(Objects.requireNonNull(otherHash, "otherHash"));
  }

  public UUID processId() {
    return processId;
  }

  public String ruleVersion() {
    return ruleVersion;
  }

  public String protocolVersion() {
    return protocolVersion;
  }

  public byte[] publicKey() {
    return publicKey.clone();
  }

  public String snapshotHash() {
    return snapshotHash;
  }

  public byte[] signature() {
    return signature.clone();
  }

  public Instant opensAt() {
    return opensAt;
  }

  public Instant closesAt() {
    return closesAt;
  }

  public SnapshotState state() {
    return state;
  }

  /** The seal version when SEALED, otherwise null. */
  public Integer sealedVersion() {
    return sealedVersion;
  }

  public List<BallotOptionSnapshot> options() {
    return options;
  }

  /** Key and signature bytes are deliberately absent. */
  @Override
  public String toString() {
    return "BallotProcessSnapshot["
        + processId
        + ", "
        + state
        + ", "
        + options.size()
        + " options]";
  }
}
