package ec.gob.sumak.config.application;

import java.time.Instant;

/** No age rule set is in force at the instant. Callers must not assume a default age. */
public final class AgeThresholdsUnavailableException extends RuntimeException {
  public AgeThresholdsUnavailableException(Instant asOf) {
    super("no age thresholds in force at " + asOf);
  }
}
