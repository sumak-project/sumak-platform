package ec.gob.sumak.notification.application.port;

import java.util.List;
import java.util.UUID;

/** FCM devices of recipients (table {@code notification_destination}, channel FCM). */
public interface DeviceStore {
  enum UpsertResult {
    REGISTERED,
    UNCHANGED
  }

  record Device(UUID id, String token) {}

  /** Creates the device or rotates its token; UNCHANGED when the same token was already active. */
  UpsertResult upsert(UUID id, UUID recipientRef, String deviceKey, String platform, String token);

  /** True when an active device was disabled. */
  boolean revoke(UUID recipientRef, String deviceKey);

  /** Disables every device of the recipient (logout, consent withdrawal); returns how many. */
  int revokeAll(UUID recipientRef);

  /** Disables one device whose token the provider rejected. */
  void disable(UUID deviceId);

  List<Device> activeDevices(UUID recipientRef);

  /** Ids of the active devices of the recipient, oldest first (no token is read). */
  List<UUID> activeDeviceIds(UUID recipientRef);

  /** The token of an active device; empty when the device was revoked or disabled. */
  java.util.Optional<String> activeToken(UUID deviceId);
}
