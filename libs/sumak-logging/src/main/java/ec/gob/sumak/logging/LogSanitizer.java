package ec.gob.sumak.logging;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Last line of defence for free-text log messages. Patterns cannot recognise every sensitive value,
 * so call sites must still avoid passing sensitive data to the logger.
 */
public final class LogSanitizer {
  public static final String MASK = "[REDACTED]";
  private static final int MAX_LENGTH = 4000;

  private record Rule(Pattern pattern, String replacement) {}

  private static final List<Rule> RULES =
      List.of(
          // JWT (three base64url segments, header starts with eyJ).
          rule("eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]*", MASK),
          rule("(?i)\\b(bearer|basic)\\s+[\\w.~+/=-]+", "$1 " + MASK),
          // URL credentials, then query strings and fragments (presigned signatures).
          rule("(?i)([a-z][a-z0-9+.-]*://)[^/\\s@]+@", "$1" + MASK + "@"),
          rule("(?i)([a-z][a-z0-9+.-]*://[^\\s?#]*)[?#]\\S+", "$1?" + MASK),
          rule("(?i)\\b(X-Amz-[\\w-]+|Signature|Expires|AWSAccessKeyId)=[^\\s&\"']+", "$1=" + MASK),
          // AWS access key ids.
          rule("\\b(AKIA|ASIA)[A-Z0-9]{16}\\b", MASK),
          // key=value / key: value for secrets, ballots, votes, photos and exact GPS.
          rule(
              "(?i)((?:password|passwd|pwd|secret|token|authorization|api[_-]?key|private[_-]?key"
                  + "|access[_-]?key|credential|signature|cedula|cédula|ballot|vote|voto"
                  + "|papeleta|latitude|longitude|lat|lng|lon|exif|photo)[\"']?\\s*[=:]\\s*)"
                  + "(\"[^\"]*\"|'[^']*'|[^\\s,;&}\\]]+)",
              "$1" + MASK),
          // PEM private keys.
          rule(
              "(?s)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(-----END [A-Z ]*PRIVATE KEY-----|$)",
              MASK),
          // Exact coordinate pairs such as -0.180653, -78.467834.
          rule("(?<![\\d.])-?\\d{1,3}\\.\\d{4,}\\s*,\\s*-?\\d{1,3}\\.\\d{4,}(?![\\d.])", MASK),
          // Ecuadorian cedula (10 digits) and RUC (13 digits).
          rule("(?<![\\w-])\\d{10}(\\d{3})?(?![\\w-])", MASK));

  private LogSanitizer() {}

  public static String sanitize(String text) {
    if (text == null) {
      return null;
    }
    String result = text;
    for (Rule rule : RULES) {
      result = rule.pattern().matcher(result).replaceAll(rule.replacement());
    }
    // Truncated after redaction so a cut cannot split a secret and hide it from the rules.
    return result.length() > MAX_LENGTH ? result.substring(0, MAX_LENGTH) : result;
  }

  private static Rule rule(String regex, String replacement) {
    return new Rule(Pattern.compile(regex), replacement);
  }
}
