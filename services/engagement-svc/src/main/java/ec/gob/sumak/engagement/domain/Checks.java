package ec.gob.sumak.engagement.domain;

import java.util.Objects;

/** Shared invariant checks. Messages never include the checked value. */
final class Checks {
  private Checks() {}

  static String text(String value, String name, int max) {
    Objects.requireNonNull(value, name);
    if (value.isBlank()) {
      throw new InvalidContentException(name + " must not be blank");
    }
    if (value.length() > max) {
      throw new InvalidContentException(name + " is longer than " + max);
    }
    return value;
  }

  static String optionalText(String value, String name, int max) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return text(value, name, max);
  }
}
