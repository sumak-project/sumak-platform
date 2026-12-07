package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkResponse;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusResponse;
import java.time.Instant;

/**
 * Response types of the notification contract. A value the contract cannot represent fails the
 * field; nothing is invented.
 */
final class NotificationViews {

  record TelegramLinkStatus(String state) {}

  record TelegramLinkOffer(String deepLink, Instant expiresAt) {}

  private NotificationViews() {}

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
