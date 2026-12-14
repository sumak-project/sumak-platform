package ec.gob.sumak.citizen.adapter.in.kafka;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Synthetic IdentityLinked envelopes in the shape identity-svc publishes (ADR-0011). */
final class IdentityEnvelopes {
  private IdentityEnvelopes() {}

  static byte[] linked(UUID eventId, UUID account, String channel, String status, long version) {
    return json(eventId, "IdentityLinked", account, channel, status, version);
  }

  static byte[] json(
      UUID eventId, String type, UUID account, String channel, String status, long version) {
    return ("{\"eventId\":\""
            + eventId
            + "\",\"eventType\":\""
            + type
            + "\",\"schemaVersion\":1,\"producer\":\"identity-svc\",\"aggregateType\":\"identity\","
            + "\"aggregateRef\":\""
            + account
            + "\",\"aggregateVersion\":\""
            + version
            + "\",\"occurredAt\":\"2026-12-06T10:00:00Z\",\"environment\":\"dev\","
            + "\"audience\":\"restricted\",\"payload\":{\"accountRef\":\""
            + account
            + "\",\"channel\":\""
            + channel
            + "\",\"status\":\""
            + status
            + "\",\"version\":\""
            + version
            + "\"}}")
        .getBytes(StandardCharsets.UTF_8);
  }
}
