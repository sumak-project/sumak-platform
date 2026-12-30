package ec.gob.sumak.voteeligibility.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Vote process aggregate. Invariants: {@code closesAt} after {@code opensAt}, at least one enabled
 * option, one option per budget program. It is created in DRAFT at row version 1. The rule,
 * territory and program references are opaque identifiers owned by other services and are not
 * validated here. No voter data of any kind belongs to this aggregate. Immutable.
 */
public final class VoteProcess {
  static final int MAX_TITLE = 220;
  static final int MAX_PROTOCOL = 40;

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
      long rowVersion) {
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
        1L);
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
      long rowVersion) {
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
        rowVersion);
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
