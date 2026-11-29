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

  /** Records the terminal state of a claimed delivery. */
  void record(ConfigRuleNotification notification, State state);
}
