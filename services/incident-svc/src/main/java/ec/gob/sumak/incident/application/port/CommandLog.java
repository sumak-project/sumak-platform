package ec.gob.sumak.incident.application.port;

import java.util.Optional;
import java.util.UUID;

/** Deduplication of report commands by (account, command id). */
public interface CommandLog {
  /** Records the command; empty when it is new, otherwise what was recorded before. */
  Optional<Recorded> claim(UUID reporterRef, UUID commandId, String digest, UUID resourceRef);

  /** Repoints a command claimed in this transaction to the incident that already existed. */
  void repoint(UUID reporterRef, UUID commandId, UUID resourceRef);

  record Recorded(String digest, UUID resourceRef) {}
}
