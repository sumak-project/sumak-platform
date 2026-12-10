package ec.gob.sumak.identity.domain;

import java.util.Objects;
import java.util.Set;

/**
 * Scope of a role assignment. The contract carries it as one string: {@code GLOBAL} or {@code
 * <TYPE>:<ref>} with the externally owned types GEO, BUDG and WORKS.
 */
public record InstitutionalScope(String type, String ref) {
  public static final int MAX_TEXT_LENGTH = 120;
  private static final String GLOBAL = "GLOBAL";
  private static final Set<String> REFERENCED_TYPES = Set.of("GEO", "BUDG", "WORKS");

  public InstitutionalScope {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(ref, "ref");
  }

  public static InstitutionalScope parse(String text) {
    Objects.requireNonNull(text, "scope");
    if (text.equals(GLOBAL)) {
      return new InstitutionalScope(GLOBAL, GLOBAL);
    }
    int separator = text.indexOf(':');
    if (text.length() > MAX_TEXT_LENGTH
        || separator < 0
        || !REFERENCED_TYPES.contains(text.substring(0, separator))) {
      throw new IllegalArgumentException("scope must be GLOBAL or GEO|BUDG|WORKS:<ref>");
    }
    String ref = text.substring(separator + 1);
    if (ref.isEmpty()
        || !ref.equals(ref.strip())
        || ref.chars().anyMatch(c -> c == '|' || Character.isISOControl(c))) {
      throw new IllegalArgumentException(
          "scope reference is blank, padded or has reserved characters");
    }
    return new InstitutionalScope(text.substring(0, separator), ref);
  }

  public static String format(String type, String ref) {
    return type.equals(GLOBAL) ? GLOBAL : type + ":" + ref;
  }

  public String text() {
    return format(type, ref);
  }
}
