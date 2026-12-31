package ec.gob.sumak.engagement.domain;

/**
 * A text in Spanish (required) and Kichwa (optional). A blank Kichwa text is stored as absent so
 * clients fall back to Spanish. The length limit is checked by the owner of the field.
 */
public record LocalizedText(String es, String ki) {
  public LocalizedText {
    java.util.Objects.requireNonNull(es, "es");
    ki = ki == null || ki.isBlank() ? null : ki;
  }

  LocalizedText bounded(String name, int max) {
    Checks.text(es, name, max);
    Checks.optionalText(ki, name + " (ki)", max);
    return this;
  }
}
