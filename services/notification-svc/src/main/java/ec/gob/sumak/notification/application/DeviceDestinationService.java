package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeviceStore;
import ec.gob.sumak.notification.application.port.IdempotencyStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers, rotates and revokes the FCM devices of a recipient. The token is never logged nor
 * returned. Registration is idempotent by command id and by (recipient, device key).
 */
public final class DeviceDestinationService {
  private static final Logger LOG = LoggerFactory.getLogger(DeviceDestinationService.class);
  private static final String REGISTER = "register_fcm_device";
  private static final String REVOKE = "revoke_fcm_device";
  private static final Pattern DEVICE_KEY = Pattern.compile("[A-Za-z0-9._:-]{8,64}");
  private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_:.\\-]{20,4096}");
  private static final Set<String> PLATFORMS = Set.of("WEB", "ANDROID", "IOS");

  private final UnitOfWork unitOfWork;
  private final DeviceStore devices;
  private final IdempotencyStore idempotency;
  private final Policy writePolicy;

  public DeviceDestinationService(
      UnitOfWork unitOfWork,
      DeviceStore devices,
      IdempotencyStore idempotency,
      Policy writePolicy) {
    this.unitOfWork = unitOfWork;
    this.devices = devices;
    this.idempotency = idempotency;
    this.writePolicy = writePolicy;
  }

  /** Returns REGISTERED or UNCHANGED. */
  public String register(
      String scopeKey,
      UUID recipientRef,
      String deviceKey,
      String platform,
      String token,
      UUID commandId) {
    if (recipientRef == null
        || commandId == null
        || deviceKey == null
        || !DEVICE_KEY.matcher(deviceKey).matches()
        || platform == null
        || !PLATFORMS.contains(platform)
        || token == null
        || !TOKEN.matcher(token).matches()) {
      LOG.atWarn()
          .addKeyValue("operation", REGISTER)
          .addKeyValue("error_code", "INVALID_REQUEST")
          .log("FCM device rejected: invalid input");
      throw new IllegalArgumentException("device is invalid");
    }
    String digest =
        TelegramDestinationService.sha256(
            recipientRef
                + "|"
                + deviceKey
                + "|"
                + platform
                + "|"
                + TelegramDestinationService.sha256(token));
    try {
      String status =
          writePolicy.execute(
              () ->
                  unitOfWork.inTransaction(
                      () ->
                          registerInTransaction(
                              scopeKey,
                              recipientRef,
                              deviceKey,
                              platform,
                              token,
                              commandId,
                              digest)));
      LOG.atInfo().addKeyValue("operation", REGISTER).log("FCM device {}", status);
      return status;
    } catch (IdempotencyConflictException conflict) {
      LOG.atWarn()
          .addKeyValue("operation", REGISTER)
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("FCM device command reused with other content");
      throw conflict;
    } catch (ResilienceException | NotificationStoreException failed) {
      throw unavailable(REGISTER, failed);
    }
  }

  private String registerInTransaction(
      String scopeKey,
      UUID recipientRef,
      String deviceKey,
      String platform,
      String token,
      UUID commandId,
      String digest) {
    var known = idempotency.find(scopeKey, REGISTER, commandId);
    if (known.isPresent()) {
      if (!known.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      return "UNCHANGED";
    }
    UUID id = NameBasedUuid.of("destination|" + recipientRef + "|FCM|" + deviceKey);
    var result = devices.upsert(id, recipientRef, deviceKey, platform, token);
    if (!idempotency.register(scopeKey, REGISTER, commandId, digest, id)) {
      throw new StaleNotificationException();
    }
    return result.name();
  }

  /** Returns REVOKED or NOT_REGISTERED. */
  public String revoke(UUID recipientRef, String deviceKey) {
    if (recipientRef == null || deviceKey == null || !DEVICE_KEY.matcher(deviceKey).matches()) {
      throw new IllegalArgumentException("device is invalid");
    }
    try {
      boolean changed =
          writePolicy.execute(
              () -> unitOfWork.inTransaction(() -> devices.revoke(recipientRef, deviceKey)));
      LOG.atInfo()
          .addKeyValue("operation", REVOKE)
          .log("FCM device {}", changed ? "REVOKED" : "NOT_REGISTERED");
      return changed ? "REVOKED" : "NOT_REGISTERED";
    } catch (ResilienceException | NotificationStoreException failed) {
      throw unavailable(REVOKE, failed);
    }
  }

  /** Revokes every device of the recipient (logout, consent withdrawal); returns the count. */
  public int revokeAll(UUID recipientRef) {
    if (recipientRef == null) {
      throw new IllegalArgumentException("recipient is required");
    }
    try {
      int count =
          writePolicy.execute(
              () -> unitOfWork.inTransaction(() -> devices.revokeAll(recipientRef)));
      LOG.atInfo().addKeyValue("operation", REVOKE).log("FCM devices revoked count={}", count);
      return count;
    } catch (ResilienceException | NotificationStoreException failed) {
      throw unavailable(REVOKE, failed);
    }
  }

  private static NotificationUnavailableException unavailable(String operation, Exception failed) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
    return new NotificationUnavailableException(failed);
  }
}
