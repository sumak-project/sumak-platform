package ec.gob.sumak.notification.application.port;

import java.util.List;
import java.util.UUID;

/** Recipients this service already knows (inbox or destination), for broadcast events. */
public interface RecipientDirectory {
  /** Distinct recipient references, at most {@code limit}, in a stable order. */
  List<UUID> knownRecipients(int limit);
}
