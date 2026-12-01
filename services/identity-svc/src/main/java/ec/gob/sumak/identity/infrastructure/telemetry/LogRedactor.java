package ec.gob.sumak.identity.infrastructure.telemetry;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Last line of defence for free-text messages, mostly from libraries. Patterns cannot recognise an
 * arbitrary subject, so application code must never put one in a message.
 */
final class LogRedactor {
  static final String MASK = "[REDACTED]";
  private static final int MAX_LENGTH = 2000;

  private record Rule(Pattern pattern, String replacement) {}

  private static final List<Rule> RULES =
      List.of(
          // PostgreSQL error details echo column values.
          rule("(?s)(Key \\([^)]*\\)=)\\(.*", "$1" + MASK),
          rule("(?s)(Failing row contains ).*", "$1" + MASK),
          rule("eyJ[\\w-]+(\\.[\\w-]*)+", MASK),
          rule("(?i)\\b(bearer|basic)\\s+[\\w.~+/=-]+", "$1 " + MASK),
          // URL credentials and query strings, which hold signatures of signed URLs.
          rule("(?i)([a-z][a-z0-9+.:-]*://)[^/\\s@]+@", "$1" + MASK + "@"),
          rule("(?i)([a-z][a-z0-9+.:-]*://[^\\s?#]*)[?#]\\S+", "$1?" + MASK),
          rule(
              // No leading word boundary, so client_secret, DB_PASSWORD or clientSecret match.
              "(?i)((?:password|passwd|pwd|secret|token|authorization|api[_-]?key|credential"
                  + "|signature|cedula|c\u00e9dula|subject|\\bsub)[\"']?\\s*[=:]\\s*)"
                  + "(\"[^\"]*\"|'[^']*'|[^\\s,;&}\\]]+)",
              "$1" + MASK),
          rule("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+", MASK),
          // Ecuadorian cedula (10 digits) and RUC (13 digits).
          rule("(?<![\\w-])\\d{10}(\\d{3})?(?![\\w-])", MASK));

  private LogRedactor() {}

  static String redact(String text) {
    if (text == null) {
      return null;
    }
    String result = text;
    for (Rule rule : RULES) {
      result = rule.pattern().matcher(result).replaceAll(rule.replacement());
    }
    // Truncated afterwards so a cut cannot split a secret and hide it from the rules.
    return result.length() > MAX_LENGTH ? result.substring(0, MAX_LENGTH) : result;
  }

  private static Rule rule(String regex, String replacement) {
    return new Rule(Pattern.compile(regex), replacement);
  }
}
