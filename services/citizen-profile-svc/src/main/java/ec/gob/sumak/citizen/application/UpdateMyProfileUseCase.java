package ec.gob.sumak.citizen.application;

import java.util.UUID;

/** Inbound port of the holder's profile edit. */
public interface UpdateMyProfileUseCase {

  /**
   * @param parishRef new parish or null to keep it
   * @param language new language code or null to keep it
   * @param expectedVersion row version the caller last read
   */
  record Command(
      UUID accountRef, UUID commandId, long expectedVersion, UUID parishRef, String language) {}

  /**
   * {@code version} is the profile version after the command; {@code changed} false for a no-op.
   */
  record Result(long version, boolean changed) {}

  Result update(Command command);
}
