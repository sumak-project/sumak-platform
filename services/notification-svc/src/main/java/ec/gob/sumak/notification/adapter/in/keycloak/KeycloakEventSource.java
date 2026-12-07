package ec.gob.sumak.notification.adapter.in.keycloak;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** Port of the poller to the identity provider; the client below is its HTTP implementation. */
interface KeycloakEventSource {
  /** Events of the UTC day of {@code since} (Keycloak filters by date only), newest first. */
  List<KeycloakEvent> fetch(Instant since) throws IOException, InterruptedException;
}
