package ec.gob.sumak.config.application;

import ec.gob.sumak.config.domain.ParameterValue;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

public record PublishConfigurationRuleCommand(
    UUID commandId,
    UUID actorRef,
    UUID revisionId,
    String ruleKey,
    long expectedVersion,
    ParameterValue value,
    Instant effectiveFrom) {
  public PublishConfigurationRuleCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(actorRef, "actorRef");
    Objects.requireNonNull(revisionId, "revisionId");
    if (ruleKey == null || ruleKey.isBlank()) {
      throw new IllegalArgumentException("ruleKey must not be blank");
    }
    if (expectedVersion < 0) {
      throw new IllegalArgumentException("expectedVersion must not be negative");
    }
    Objects.requireNonNull(value, "value");
    effectiveFrom =
        Objects.requireNonNull(effectiveFrom, "effectiveFrom").truncatedTo(ChronoUnit.MICROS);
  }

  /** Idempotency scope: command ids are unique per acting account. */
  public String scopeKey() {
    return "actor:" + actorRef;
  }

  /**
   * SHA-256 of the requested change. The revision id is excluded because the server may generate a
   * new one on each retry.
   */
  public String requestDigest() {
    var canonical = new StringBuilder();
    for (String part :
        new String[] {
          ruleKey,
          Long.toString(expectedVersion),
          value.type().name(),
          value.toJson(),
          effectiveFrom.toString()
        }) {
      canonical.append(part.length()).append(':').append(part);
    }
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 is unavailable", impossible);
    }
  }
}
