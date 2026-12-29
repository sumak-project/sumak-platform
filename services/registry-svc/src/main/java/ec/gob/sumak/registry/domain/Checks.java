package ec.gob.sumak.registry.domain;

import java.util.Objects;

/** Shared invariant checks. Messages never include the checked value. */
final class Checks {
  private Checks() {}

  static String text(String value, String name, int max) {
    Objects.requireNonNull(value, name);
    if (value.isBlank()) {
      throw new InvalidRegistryDataException(name + " must not be blank");
    }
    if (value.length() > max) {
      throw new InvalidRegistryDataException(name + " is longer than " + max);
    }
    return value;
  }

  /** A 64 character lowercase hexadecimal digest (SHA-256 or HMAC-SHA-256). */
  static String hex64(String value, String name) {
    Objects.requireNonNull(value, name);
    if (value.length() != 64 || !value.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
      throw new InvalidRegistryDataException(name + " must be 64 hexadecimal characters");
    }
    return value;
  }

  static byte[] cipher(byte[] value, String name) {
    Objects.requireNonNull(value, name);
    if (value.length == 0) {
      throw new InvalidRegistryDataException(name + " must not be empty");
    }
    return value.clone();
  }
}
