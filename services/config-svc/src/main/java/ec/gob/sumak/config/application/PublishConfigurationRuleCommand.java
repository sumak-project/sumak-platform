package ec.gob.sumak.config.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record PublishConfigurationRuleCommand(
    UUID commandId, UUID revisionId, String ruleKey, long expectedVersion, Instant effectiveFrom) {
  public PublishConfigurationRuleCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(revisionId, "revisionId");
    if (ruleKey == null || ruleKey.isBlank()) {
      throw new IllegalArgumentException("ruleKey must not be blank");
    }
    if (expectedVersion < 0) {
      throw new IllegalArgumentException("expectedVersion must not be negative");
    }
    Objects.requireNonNull(effectiveFrom, "effectiveFrom");
  }
}
