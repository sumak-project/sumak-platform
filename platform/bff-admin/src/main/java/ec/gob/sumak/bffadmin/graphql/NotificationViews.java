package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkResponse;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusResponse;
import ec.gob.sumak.contracts.notification.v1.RegisterDeviceResponse;
import ec.gob.sumak.contracts.notification.v1.RevokeDeviceResponse;
import java.time.Instant;

/**
 * Response types of the notification contract. A value the contract cannot represent fails the
 * field; nothing is invented.
 */
final class NotificationViews {

  record TelegramLinkStatus(String state) {}

  record TelegramLinkOffer(String deepLink, Instant expiresAt) {}

  record DeviceRegistration(String status) {}

  record DeviceRevocation(String status) {}

  private NotificationViews() {}

  /** An unknown status keeps a name that the GraphQL enum rejects. */
  static DeviceRegistration registration(RegisterDeviceResponse source) {
    return new DeviceRegistration(source.getStatus());
  }

  static DeviceRevocation revocation(RevokeDeviceResponse source) {
    return new DeviceRevocation(source.getStatus());
  }

  /** An unknown state keeps a name that the GraphQL enum rejects. */
  static TelegramLinkStatus status(GetTelegramLinkStatusResponse source) {
    return new TelegramLinkStatus(source.getState());
  }

  static TelegramLinkOffer offer(CreateTelegramLinkResponse source) {
    return new TelegramLinkOffer(
        source.getDeepLink(),
        // A missing expiry is not replaced by the epoch; the non-null field fails instead.
        source.hasExpiresAt() ? Wire.instant(source.getExpiresAt()) : null);
  }
}
