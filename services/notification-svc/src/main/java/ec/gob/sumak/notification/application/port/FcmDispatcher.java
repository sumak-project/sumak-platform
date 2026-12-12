package ec.gob.sumak.notification.application.port;

import java.util.UUID;

/** Outbound port to the FCM push channel. One attempt per call; the token is never logged. */
public interface FcmDispatcher {
  record Message(UUID deliveryId, String token, String title, String body) {}

  enum Outcome {
    SENT,
    /** The token is unknown or expired: the device must be disabled. */
    INVALID_TOKEN,
    FAILED,
    /** The provider did not process the request: it may be tried again. */
    RETRY_NOT_SENT,
    /** The provider may have processed it: never resend. */
    UNKNOWN
  }

  record Attempt(Outcome outcome, String reasonCode) {}

  Attempt send(Message message);
}
