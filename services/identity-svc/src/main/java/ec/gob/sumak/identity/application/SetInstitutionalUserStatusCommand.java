package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.AccountStatus;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Status change requested by an authenticated actor. {@code actorAccountId} must come from the
 * authenticated principal, never from client input. The reason is a code, so that no free text or
 * personal data reaches the security event log.
 */
public record SetInstitutionalUserStatusCommand(
    UUID actorAccountId,
    UUID targetAccountId,
    AccountStatus status,
    String reasonCode,
    long expectedVersion,
    UUID commandId) {

  private static final Pattern REASON_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,47}");

  public SetInstitutionalUserStatusCommand {
    Objects.requireNonNull(actorAccountId, "actorAccountId");
    Objects.requireNonNull(targetAccountId, "targetAccountId");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(reasonCode, "reasonCode");
    Objects.requireNonNull(commandId, "commandId");
    if (status == AccountStatus.PENDING) {
      throw new IllegalArgumentException("status PENDING cannot be requested");
    }
    if (!REASON_CODE.matcher(reasonCode).matches()) {
      throw new IllegalArgumentException("reasonCode must match " + REASON_CODE.pattern());
    }
    if (expectedVersion < 0) {
      throw new IllegalArgumentException("expectedVersion must not be negative");
    }
  }
}
