package ec.gob.sumak.config.application.port;

import java.time.Instant;

public interface NotificationGateway {
  /** What one attempt proved. */
  enum Outcome {
    /** Terminal: the receiver confirmed the message. */
    SENT,
    /** Terminal: the receiver reports a permanent failure, or rejected the request. */
    FAILED,
    /** Terminal: whether a message was sent cannot be established. */
    UNKNOWN,
    /** Retryable, and nothing was sent. */
    RETRY_NOT_SENT,
    /** Retryable, and a message may have been sent. */
    RETRY_UNCERTAIN
  }

  /** {@code reason} is a short code that holds no URL, secret or payload. */
  record Attempt(Outcome outcome, String reason) {}

  /** Performs one attempt. Delivery problems are returned, not thrown. */
  Attempt send(ConfigRuleNotification notification, Instant sentAt);
}
