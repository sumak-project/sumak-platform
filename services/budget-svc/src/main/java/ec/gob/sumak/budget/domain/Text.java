package ec.gob.sumak.budget.domain;

import java.util.Objects;

/** Field validation shared by the aggregates. */
final class Text {
  private Text() {}

  static String required(String value, String field, int max) {
    Objects.requireNonNull(value, field);
    if (value.isBlank() || value.length() > max) {
      throw new IllegalArgumentException(field + " must be 1.." + max + " characters");
    }
    return value;
  }
}
