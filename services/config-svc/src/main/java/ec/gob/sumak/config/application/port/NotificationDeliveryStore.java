package ec.gob.sumak.config.application.port;

import java.time.Instant;
import java.util.Optional;

public interface NotificationDeliveryStore {
  enum State {
    SENT,
    FAILED,
    UNKNOWN
  }

  /**
   * Claims the oldest committed event that occurred at or after {@code occurredAfter} and has no
   * delivery record. A claimed event is never returned again.
   */
  Optional<ConfigRuleNotification> claimNext(Instant now, Instant occurredAfter);

  /**
   * Records the terminal state and a fixed, non-sensitive reason code of a claimed delivery.
   *
   * <p>The reason is inspectable operational evidence and must not contain a URL, credential,
   * payload, chat identifier, or free-form remote error.
   */
  void record(ConfigRuleNotification notification, State state, String terminalReasonCode);
}
