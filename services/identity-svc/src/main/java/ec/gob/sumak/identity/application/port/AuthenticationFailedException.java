package ec.gob.sumak.identity.application.port;

import java.util.Objects;

/** Rejected authentication. It carries a reason only: no token, claim, subject or cause. */
public final class AuthenticationFailedException extends RuntimeException {
  /** Why authentication was rejected. */
  public enum Reason {
    MISSING_CREDENTIALS,
    INVALID_CREDENTIALS,
    EXPIRED_CREDENTIALS,
    ACCOUNT_NOT_AUTHORIZED,
    PROVIDER_UNAVAILABLE
  }

  private final Reason reason;

  public AuthenticationFailedException(Reason reason) {
    super("authentication failed: " + Objects.requireNonNull(reason, "reason"));
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
