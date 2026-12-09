package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.IdempotencyStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Links and unlinks the Telegram destination of a recipient. Only the SHA-256 of the E.164 phone
 * and the chat id are stored; neither is ever logged. Link is idempotent by command id.
 */
public final class TelegramDestinationService {
  private static final Logger LOG = LoggerFactory.getLogger(TelegramDestinationService.class);
  private static final String LINK = "link_telegram_destination";
  private static final String UNLINK = "unlink_telegram_destination";
  private static final Pattern PHONE = Pattern.compile("\\+[1-9][0-9]{7,14}");
  private static final Pattern CHAT = Pattern.compile("-?[0-9]{1,20}");

  private final UnitOfWork unitOfWork;
  private final DestinationStore destinations;
  private final IdempotencyStore idempotency;
  private final Policy writePolicy;

  public TelegramDestinationService(
      UnitOfWork unitOfWork,
      DestinationStore destinations,
      IdempotencyStore idempotency,
      Policy writePolicy) {
    this.unitOfWork = unitOfWork;
    this.destinations = destinations;
    this.idempotency = idempotency;
    this.writePolicy = writePolicy;
  }

  /** Returns LINKED or UNCHANGED. */
  public String link(
      String scopeKey, UUID recipientRef, String phoneE164, String chatId, UUID commandId) {
    if (recipientRef == null
        || commandId == null
        || phoneE164 == null
        || !PHONE.matcher(phoneE164).matches()
        || chatId == null
        || !CHAT.matcher(chatId).matches()) {
      LOG.atWarn()
          .addKeyValue("operation", LINK)
          .addKeyValue("error_code", "INVALID_REQUEST")
          .log("Telegram destination rejected: invalid input");
      throw new IllegalArgumentException("destination is invalid");
    }
    String phoneHash = sha256(phoneE164);
    String digest = sha256(recipientRef + "|" + phoneHash + "|" + sha256(chatId));
    try {
      String status =
          writePolicy.execute(
              () ->
                  unitOfWork.inTransaction(
                      () ->
                          linkInTransaction(
                              scopeKey, recipientRef, phoneHash, chatId, commandId, digest)));
      LOG.atInfo().addKeyValue("operation", LINK).log("Telegram destination {}", status);
      return status;
    } catch (IdempotencyConflictException conflict) {
      LOG.atWarn()
          .addKeyValue("operation", LINK)
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("Telegram destination command reused with other content");
      throw conflict;
    } catch (ResilienceException | NotificationStoreException failed) {
      LOG.atError()
          .addKeyValue("operation", LINK)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
  }

  private String linkInTransaction(
      String scopeKey,
      UUID recipientRef,
      String phoneHash,
      String chatId,
      UUID commandId,
      String digest) {
    var known = idempotency.find(scopeKey, LINK, commandId);
    if (known.isPresent()) {
      if (!known.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      return "UNCHANGED";
    }
    UUID id = NameBasedUuid.of("destination|" + recipientRef + "|TELEGRAM");
    var result = destinations.upsert(id, recipientRef, phoneHash, chatId);
    if (!idempotency.register(scopeKey, LINK, commandId, digest, id)) {
      throw new StaleNotificationException();
    }
    return result.name();
  }

  /** Returns UNLINKED or NOT_LINKED. */
  public String unlink(UUID recipientRef) {
    if (recipientRef == null) {
      throw new IllegalArgumentException("recipient is required");
    }
    try {
      boolean changed =
          writePolicy.execute(
              () -> unitOfWork.inTransaction(() -> destinations.deactivate(recipientRef)));
      LOG.atInfo()
          .addKeyValue("operation", UNLINK)
          .log("Telegram destination {}", changed ? "UNLINKED" : "NOT_LINKED");
      return changed ? "UNLINKED" : "NOT_LINKED";
    } catch (ResilienceException | NotificationStoreException failed) {
      LOG.atError()
          .addKeyValue("operation", UNLINK)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
  }

  static String sha256(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 is required by the platform", impossible);
    }
  }
}
