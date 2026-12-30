package ec.gob.sumak.voteeligibility.domain;

import java.util.Objects;

/** Shared invariant checks. Messages never include the checked value. */
final class Checks {
  private Checks() {}

  static String text(String value, String name, int max) {
    Objects.requireNonNull(value, name);
    if (value.isBlank()) {
      throw new InvalidVoteProcessException(name + " must not be blank");
    }
    if (value.length() > max) {
      throw new InvalidVoteProcessException(name + " is longer than " + max);
    }
    return value;
  }
}
