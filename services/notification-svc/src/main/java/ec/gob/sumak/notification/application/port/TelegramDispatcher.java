package ec.gob.sumak.notification.application.port;

import java.util.Map;
import java.util.UUID;

/** Outbound port to the Telegram channel (signed webhook to n8n). One attempt per call. */
public interface TelegramDispatcher {
  /**
   * @param variables allowed template variables in snake_case; the adapter maps them to the
   *     receiver's names. The chat id is never logged.
   */
  record Message(
      UUID deliveryId, String chatId, String templateCode, Map<String, String> variables) {}

  enum Outcome {
    SENT,
    FAILED,
    UNKNOWN,
    /** The receiver did not process the request: it may be tried again. */
    RETRY_NOT_SENT,
    /** The receiver may have processed it: never resend. */
    RETRY_UNCERTAIN
  }

  record Attempt(Outcome outcome, String reasonCode) {}

  Attempt send(Message message);
}
