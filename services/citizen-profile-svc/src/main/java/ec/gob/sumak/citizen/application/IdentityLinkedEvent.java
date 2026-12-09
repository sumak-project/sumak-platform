package ec.gob.sumak.citizen.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * IdentityLinked fact (contracts/events/identity-v1.asyncapi.yaml): envelope eventId, occurredAt,
 * aggregateVersion plus payload accountRef, channel, status. It carries no cedula and no token.
 * {@code digest} identifies the content: the same eventId with another digest is an integrity
 * error.
 */
public record IdentityLinkedEvent(
    UUID eventId,
    UUID accountRef,
    String channel,
    String status,
    long aggregateVersion,
    Instant occurredAt,
    String digest) {

  public static final String EVENT_TYPE = "IdentityLinked";
  public static final String CHANNEL_CITIZEN = "CITIZEN";

  public IdentityLinkedEvent {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(accountRef, "accountRef");
    Objects.requireNonNull(channel, "channel");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(digest, "digest");
    if (aggregateVersion < 1) {
      throw new IllegalArgumentException("aggregateVersion must be >= 1");
    }
  }

  /** Builds the event computing the SHA-256 digest over its canonical business content. */
  public static IdentityLinkedEvent of(
      UUID eventId,
      UUID accountRef,
      String channel,
      String status,
      long aggregateVersion,
      Instant occurredAt) {
    return new IdentityLinkedEvent(
        eventId,
        accountRef,
        channel,
        status,
        aggregateVersion,
        occurredAt,
        sha256(
            String.join(
                "|",
                EVENT_TYPE,
                accountRef.toString(),
                channel,
                status,
                Long.toString(aggregateVersion),
                occurredAt.toString())));
  }

  private static String sha256(String canonical) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 unavailable", impossible);
    }
  }
}
