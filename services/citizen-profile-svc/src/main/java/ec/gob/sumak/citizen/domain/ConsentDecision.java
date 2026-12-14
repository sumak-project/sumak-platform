package ec.gob.sumak.citizen.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One consent decision (grant or revocation) of a citizen for a purpose and policy text version.
 * Immutable and append-only: a later decision supersedes it, it is never edited. Nothing is
 * preselected (no decision means no consent).
 */
public record ConsentDecision(
    UUID id,
    UUID citizenId,
    String purpose,
    String policyVersion,
    boolean granted,
    Instant decidedAt,
    String channel) {

  public static final Set<String> CHANNELS = Set.of("MOBILE", "WEB");
  private static final Pattern PURPOSE_CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,47}");
  private static final Pattern POLICY_VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,31}");

  public ConsentDecision {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(citizenId, "citizenId");
    Objects.requireNonNull(decidedAt, "decidedAt");
    if (purpose == null || !PURPOSE_CODE.matcher(purpose).matches()) {
      throw new IllegalArgumentException("purpose must be a short code");
    }
    if (policyVersion == null || !POLICY_VERSION.matcher(policyVersion).matches()) {
      throw new IllegalArgumentException("policyVersion must be a short version code");
    }
    if (channel == null || !CHANNELS.contains(channel)) {
      throw new IllegalArgumentException("channel is not supported");
    }
  }

  /** True when {@code other} repeats this decision (same outcome on the same policy version). */
  public boolean sameOutcomeAs(String otherPolicyVersion, boolean otherGranted) {
    return policyVersion.equals(otherPolicyVersion) && granted == otherGranted;
  }
}
