package ec.gob.sumak.notification.application;

import java.util.Map;
import java.util.UUID;

/**
 * What an event turns into: the template code (the same code exists for IN_APP and TELEGRAM), the
 * recipient (null means broadcast) and the allowed variables (snake_case, no personal data).
 */
public record NotificationPlan(
    String templateCode, UUID recipientRef, Map<String, String> variables) {
  public boolean isBroadcast() {
    return recipientRef == null;
  }
}
