package ec.gob.sumak.observability;

import ec.gob.sumak.logging.LogSanitizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Applies the {@link LogSanitizer} rules to span names and attributes (ADR-0008 "Sensitive data in
 * telemetry"). Sensitive attribute keys have their whole value masked.
 */
public final class SpanSanitizer {
  private static final Pattern SENSITIVE_KEY =
      Pattern.compile(
          "(?iu)(password|passwd|pwd|secret|token|authorization|api[_.-]?key|private[_.-]?key"
              + "|access[_.-]?key|credential|signature|cedula|cédula|ballot|vote|voto|papeleta"
              + "|latitude|longitude|exif|photo|presigned)");

  private SpanSanitizer() {}

  public static String sanitizeValue(String key, String value) {
    if (value == null) {
      return null;
    }
    if (key != null && isSensitiveKey(key)) {
      return LogSanitizer.MASK;
    }
    return LogSanitizer.sanitize(value);
  }

  public static boolean isSensitiveKey(String key) {
    String lower = key.toLowerCase(Locale.ROOT);
    return SENSITIVE_KEY.matcher(key).find()
        || lower.equals("lat")
        || lower.equals("lng")
        || lower.equals("lon");
  }

  public static String sanitizeName(String name) {
    return LogSanitizer.sanitize(name);
  }

  /** Exceptions are recorded by class name only; messages can quote sensitive values. */
  public static String errorType(Throwable error) {
    return error == null ? null : error.getClass().getName();
  }
}
