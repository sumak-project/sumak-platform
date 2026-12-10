package ec.gob.sumak.config.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * One immutable value of a parameter, effective in {@code [effectiveFrom, effectiveUntil)}.
 * Instants keep the microsecond precision of the store. {@code effectiveUntil} is null while open.
 */
public record ConfigurationRuleRevision(
    UUID revisionId,
    String ruleKey,
    long version,
    ParameterValue value,
    ConfigurationRuleStatus status,
    Instant effectiveFrom,
    Instant effectiveUntil,
    UUID approvedByRef,
    Instant publishedAt) {

  public ConfigurationRuleRevision {
    Objects.requireNonNull(revisionId, "revisionId");
    if (ruleKey == null || ruleKey.isBlank()) {
      throw new IllegalArgumentException("ruleKey must not be blank");
    }
    if (version < 1) {
      throw new IllegalArgumentException("version must be positive");
    }
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(status, "status");
    effectiveFrom =
        Objects.requireNonNull(effectiveFrom, "effectiveFrom").truncatedTo(ChronoUnit.MICROS);
    if (effectiveUntil != null) {
      effectiveUntil = effectiveUntil.truncatedTo(ChronoUnit.MICROS);
      if (!effectiveUntil.isAfter(effectiveFrom)) {
        throw new IllegalArgumentException("effectiveUntil must be after effectiveFrom");
      }
    }
    Objects.requireNonNull(approvedByRef, "approvedByRef");
    publishedAt = Objects.requireNonNull(publishedAt, "publishedAt").truncatedTo(ChronoUnit.MICROS);
  }

  /**
   * Whether this revision was published for {@code instant}: from inclusive, until exclusive. A
   * superseded revision stays in force until its successor starts.
   */
  public boolean isEffectiveAt(Instant instant) {
    Objects.requireNonNull(instant, "instant");
    return status != ConfigurationRuleStatus.DRAFT
        && !instant.isBefore(effectiveFrom)
        && (effectiveUntil == null || instant.isBefore(effectiveUntil));
  }

  /**
   * Closes this revision where its successor starts. Only a published revision can be superseded.
   * The successor must start strictly later, so the value and the interval already in force are
   * never rewritten.
   */
  public ConfigurationRuleRevision supersededAt(Instant successorEffectiveFrom) {
    if (status != ConfigurationRuleStatus.PUBLISHED) {
      throw new IllegalStateException("only a PUBLISHED revision can be superseded, not " + status);
    }
    return new ConfigurationRuleRevision(
        revisionId,
        ruleKey,
        version,
        value,
        ConfigurationRuleStatus.SUPERSEDED,
        effectiveFrom,
        Objects.requireNonNull(successorEffectiveFrom, "successorEffectiveFrom"),
        approvedByRef,
        publishedAt);
  }
}
