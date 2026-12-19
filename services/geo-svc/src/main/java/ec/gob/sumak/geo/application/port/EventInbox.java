package ec.gob.sumak.geo.application.port;

import java.util.UUID;

public interface EventInbox {
  enum Registration {
    RECORDED,
    DUPLICATE,
    DIGEST_MISMATCH
  }

  /** Must run inside the transaction of the effect. */
  Registration register(UUID eventId, String eventType, String payloadDigest);
}
