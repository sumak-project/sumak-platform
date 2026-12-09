package ec.gob.sumak.identity.application.port;

import java.time.Instant;
import java.util.UUID;

/** Append-only security facts; never receives credentials, tokens or free text. */
public interface IdentitySecurityEventLog {
  void append(
      UUID eventId,
      UUID accountId,
      String kind,
      String outcome,
      Instant occurredAt,
      String reasonCode);
}
