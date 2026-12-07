package ec.gob.sumak.citizen.application;

import java.util.UUID;

/** Inbound port of the holder's consent decision (grant or revocation). */
public interface UpdateMyConsentUseCase {

  record Command(
      UUID accountRef,
      UUID commandId,
      String purpose,
      boolean granted,
      String policyVersion,
      String channel) {}

  /**
   * {@code consentRef} identifies the decision in force after the command; {@code version} is the
   * profile version; {@code changed} false when the same decision was already the latest.
   */
  record Result(UUID consentRef, long version, boolean changed) {}

  Result update(Command command);
}
