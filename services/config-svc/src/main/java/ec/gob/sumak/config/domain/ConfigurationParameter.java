package ec.gob.sumak.config.domain;

import java.util.Objects;
import java.util.UUID;

/** Identity of a configurable parameter; its values live in revisions. */
public record ConfigurationParameter(
    UUID parameterId,
    String key,
    String description,
    ParameterValueType valueType,
    boolean enabled) {

  public ConfigurationParameter {
    Objects.requireNonNull(parameterId, "parameterId");
    requireText(key, 100, "key");
    requireText(description, 500, "description");
    Objects.requireNonNull(valueType, "valueType");
  }

  private static void requireText(String text, int maxLength, String field) {
    if (text == null || text.isBlank() || text.length() > maxLength) {
      throw new IllegalArgumentException(
          field + " must not be blank or exceed " + maxLength + " characters");
    }
  }
}
