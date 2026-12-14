package ec.gob.sumak.notification.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Single-use "Connect with Telegram" tokens (table {@code telegram_link_token}). Only the SHA-256
 * of a token is ever stored or passed through this port.
 */
public interface LinkTokenStore {

  /** What a token resolved to; {@code replay} when the same chat already used it. */
  record Claim(UUID recipientRef, String displayName, String phoneHash, boolean replay) {}

  /** Stores a new token and invalidates the earlier unused tokens of the recipient. */
  void issue(
      String tokenHash, UUID recipientRef, String displayName, String phoneHash, Instant expiresAt);

  /**
   * Atomically marks an unused, unexpired token as used by the chat. The same chat repeating the
   * call gets {@code replay = true}; an unknown, expired or foreign-used token yields empty.
   */
  Optional<Claim> claim(String tokenHash, String chatHash, Instant now);

  /** True when the recipient has an unused link token that has not expired at {@code now}. */
  boolean hasPending(UUID recipientRef, Instant now);

  /** Removes tokens expired or used before {@code cutoff}; returns the number of rows. */
  int purgeBefore(Instant cutoff);
}
