package ec.gob.sumak.registry.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A document number in canonical form: no spaces or hyphens, upper case, 5 to 20 letters or digits.
 * Messages and {@code toString} never include the value.
 */
public final class NormalizedDocument {
  private static final Pattern CANONICAL = Pattern.compile("[A-Z0-9]{5,20}");

  private final String value;

  private NormalizedDocument(String value) {
    this.value = value;
  }

  public static NormalizedDocument of(String raw) {
    Objects.requireNonNull(raw, "document");
    var canonical = raw.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    if (!CANONICAL.matcher(canonical).matches()) {
      throw new InvalidRegistryDataException("document is not in a valid format");
    }
    return new NormalizedDocument(canonical);
  }

  /** The canonical text, only to be handed to the key custody port. */
  public String value() {
    return value;
  }

  @Override
  public String toString() {
    return "NormalizedDocument[redacted]";
  }
}
