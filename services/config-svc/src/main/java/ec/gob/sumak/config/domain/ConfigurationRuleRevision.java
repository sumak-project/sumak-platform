package ec.gob.sumak.config.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record ConfigurationRuleRevision(
    UUID revisionId,
    String ruleKey,
    long version,
    ConfigurationRuleStatus status,
    Instant effectiveFrom,
    Instant publishedAt) {

  public ConfigurationRuleRevision {
    Objects.requireNonNull(revisionId, "revisionId");
    if (ruleKey == null || ruleKey.isBlank()) {
      throw new IllegalArgumentException("ruleKey must not be blank");
    }
    if (version < 0) {
      throw new IllegalArgumentException("version must not be negative");
    }
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(effectiveFrom, "effectiveFrom");
    Objects.requireNonNull(publishedAt, "publishedAt");
  }
}
