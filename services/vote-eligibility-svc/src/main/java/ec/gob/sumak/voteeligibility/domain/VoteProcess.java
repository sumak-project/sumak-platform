package ec.gob.sumak.voteeligibility.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Vote process aggregate. Invariants: {@code closesAt} after {@code opensAt}, at least one enabled
 * option, one option per budget program. It is created in DRAFT at row version 1 and opened once
 * (DRAFT to OPEN) with the hash of the snapshot the urna accepted. The rule, territory and program
 * references are opaque identifiers owned by other services and are not validated here. No voter
 * data of any kind belongs to this aggregate. Immutable.
 */
public final class VoteProcess {
  static final int MAX_TITLE = 220;
  static final int MAX_PROTOCOL = 40;
  private static final java.util.regex.Pattern SHA256_HEX =
      java.util.regex.Pattern.compile("[0-9a-f]{64}");

  private final UUID id;
  private final String title;
  private final Instant opensAt;
  private final Instant closesAt;
  private final VoteProcessStatus status;
  private final UUID ruleRef;
  private final String protocolVersion;
  private final UUID territoryVersionRef;
  private final List<VoteOption> options;
  private final Instant createdAt;
  private final Instant updatedAt;
  private final long rowVersion;
  private final String snapshotHash;
  private final ProcessText text;

  @SuppressWarnings("java:S107") // one parameter per stored column
  private VoteProcess(
      UUID id,
      String title,
      Instant opensAt,
      Instant closesAt,
      VoteProcessStatus status,
      UUID ruleRef,
      String protocolVersion,
      UUID territoryVersionRef,
      List<VoteOption> options,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      String snapshotHash,
      ProcessText text) {
    this.id = Objects.requireNonNull(id, "id");
    this.title = Checks.text(title, "title", MAX_TITLE);
    this.opensAt = Objects.requireNonNull(opensAt, "opensAt");
    this.closesAt = Objects.requireNonNull(closesAt, "closesAt");
    if (!closesAt.isAfter(opensAt)) {
      throw new InvalidVoteProcessException("closesAt must be after opensAt");
    }
    this.status = Objects.requireNonNull(status, "status");
    this.ruleRef = Objects.requireNonNull(ruleRef, "ruleRef");
    this.protocolVersion = Checks.text(protocolVersion, "protocolVersion", MAX_PROTOCOL);
    this.territoryVersionRef = territoryVersionRef;
    this.options = checkedOptions(options);
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    if (rowVersion < 1) {
      throw new InvalidVoteProcessException("rowVersion must be positive");
    }
    this.rowVersion = rowVersion;
    this.snapshotHash = checkedHash(snapshotHash, status);
    this.text = Objects.requireNonNull(text, "text");
  }

  private static String checkedHash(String hash, VoteProcessStatus status) {
    if (hash == null) {
      if (status != VoteProcessStatus.DRAFT) {
        throw new InvalidVoteProcessException("snapshotHash is required once the process is open");
      }
      return null;
    }
    if (!SHA256_HEX.matcher(hash).matches()) {
      throw new InvalidVoteProcessException("snapshotHash must be 64 lowercase hex characters");
    }
    return hash;
  }

  private static List<VoteOption> checkedOptions(List<VoteOption> candidates) {
    Objects.requireNonNull(candidates, "options");
    var copy = List.copyOf(candidates);
    if (copy.stream().noneMatch(VoteOption::enabled)) {
      throw new InvalidVoteProcessException("at least one enabled option is required");
    }
    var programs = new HashSet<UUID>();
    for (var option : copy) {
      if (!programs.add(option.programRef())) {
        throw new InvalidVoteProcessException("programRef must be unique within the process");
      }
    }
    return copy;
  }

  /** A new process in DRAFT at row version 1. */
  @SuppressWarnings("java:S107") // the creation command carries these fields
  public static VoteProcess draft(
      UUID id,
      String title,
      Instant opensAt,
      Instant closesAt,
      UUID ruleRef,
      String protocolVersion,
      UUID territoryVersionRef,
      List<VoteOption> options,
      Instant now) {
    return draft(
        id,
        title,
        opensAt,
        closesAt,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        options,
        ProcessText.NONE,
        now);
  }

  /** A new process in DRAFT with its presentation text. */
  @SuppressWarnings("java:S107") // the creation command carries these fields
  public static VoteProcess draft(
      UUID id,
      String title,
      Instant opensAt,
      Instant closesAt,
      UUID ruleRef,
      String protocolVersion,
      UUID territoryVersionRef,
      List<VoteOption> options,
      ProcessText text,
      Instant now) {
    return new VoteProcess(
        id,
        title,
        opensAt,
        closesAt,
        VoteProcessStatus.DRAFT,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        options,
        now,
        now,
        1L,
        null,
        text);
  }

  @SuppressWarnings("java:S107") // one parameter per stored column
  public static VoteProcess restore(
      UUID id,
      String title,
      Instant opensAt,
      Instant closesAt,
      VoteProcessStatus status,
      UUID ruleRef,
      String protocolVersion,
      UUID territoryVersionRef,
      List<VoteOption> options,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      String snapshotHash) {
    return restore(
        id,
        title,
        opensAt,
        closesAt,
        status,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        options,
        createdAt,
        updatedAt,
        rowVersion,
        snapshotHash,
        ProcessText.NONE);
  }

  @SuppressWarnings("java:S107") // one parameter per stored column
  public static VoteProcess restore(
      UUID id,
      String title,
      Instant opensAt,
      Instant closesAt,
      VoteProcessStatus status,
      UUID ruleRef,
      String protocolVersion,
      UUID territoryVersionRef,
      List<VoteOption> options,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      String snapshotHash,
      ProcessText text) {
    return new VoteProcess(
        id,
        title,
        opensAt,
        closesAt,
        status,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        options,
        createdAt,
        updatedAt,
        rowVersion,
        snapshotHash,
        text);
  }

  /**
   * Opens a DRAFT process once the urna accepted the snapshot: status OPEN, the snapshot hash
   * recorded and the row version incremented. Any other status is a state error.
   */
  public VoteProcess open(String snapshotHash, Instant now) {
    Objects.requireNonNull(snapshotHash, "snapshotHash");
    Objects.requireNonNull(now, "now");
    if (status != VoteProcessStatus.DRAFT) {
      throw new VoteProcessStateException("only a DRAFT process can be opened");
    }
    return new VoteProcess(
        id,
        title,
        opensAt,
        closesAt,
        VoteProcessStatus.OPEN,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        options,
        createdAt,
        now,
        rowVersion + 1,
        snapshotHash,
        text);
  }

  /** Closes an OPEN process: status CLOSED and the row version incremented. */
  public VoteProcess close(Instant now) {
    Objects.requireNonNull(now, "now");
    if (status != VoteProcessStatus.OPEN) {
      throw new VoteProcessNotOpenException("only an OPEN process can be closed");
    }
    return copy(title, opensAt, closesAt, VoteProcessStatus.CLOSED, options, text, now);
  }

  /** Replaces the title, window and presentation text of a DRAFT process. */
  public VoteProcess revise(
      String newTitle, Instant newOpensAt, Instant newClosesAt, ProcessText newText, Instant now) {
    requireDraft();
    return copy(newTitle, newOpensAt, newClosesAt, status, options, newText, now);
  }

  /** Adds an option to a DRAFT process; a repeated program reference is invalid. */
  public VoteProcess withOption(VoteOption option, Instant now) {
    requireDraft();
    var all = new java.util.ArrayList<>(options);
    all.add(Objects.requireNonNull(option, "option"));
    return copy(title, opensAt, closesAt, status, all, text, now);
  }

  /** Replaces one option of a DRAFT process with its revised form. */
  public VoteProcess withOptionReplaced(VoteOption revised, Instant now) {
    requireDraft();
    if (options.stream().noneMatch(o -> o.id().equals(revised.id()))) {
      throw new OptionNotFoundException();
    }
    var all = options.stream().map(o -> o.id().equals(revised.id()) ? revised : o).toList();
    return copy(title, opensAt, closesAt, status, all, text, now);
  }

  public Optional<VoteOption> option(UUID optionId) {
    return options.stream().filter(o -> o.id().equals(optionId)).findFirst();
  }

  public ProcessText text() {
    return text;
  }

  private void requireDraft() {
    if (status != VoteProcessStatus.DRAFT) {
      throw new VoteProcessStateException("only a DRAFT process can be edited");
    }
  }

  @SuppressWarnings("java:S107") // internal copy with the changed parts
  private VoteProcess copy(
      String newTitle,
      Instant newOpensAt,
      Instant newClosesAt,
      VoteProcessStatus newStatus,
      List<VoteOption> newOptions,
      ProcessText newText,
      Instant now) {
    return new VoteProcess(
        id,
        newTitle,
        newOpensAt,
        newClosesAt,
        newStatus,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        newOptions,
        createdAt,
        now,
        rowVersion + 1,
        snapshotHash,
        newText);
  }

  public Optional<String> snapshotHash() {
    return Optional.ofNullable(snapshotHash);
  }

  public UUID id() {
    return id;
  }

  public String title() {
    return title;
  }

  public Instant opensAt() {
    return opensAt;
  }

  public Instant closesAt() {
    return closesAt;
  }

  public VoteProcessStatus status() {
    return status;
  }

  public UUID ruleRef() {
    return ruleRef;
  }

  public String protocolVersion() {
    return protocolVersion;
  }

  public Optional<UUID> territoryVersionRef() {
    return Optional.ofNullable(territoryVersionRef);
  }

  public List<VoteOption> options() {
    return options;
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
    return "VoteProcess[id=" + id + ", status=" + status + ", rowVersion=" + rowVersion + "]";
  }
}
