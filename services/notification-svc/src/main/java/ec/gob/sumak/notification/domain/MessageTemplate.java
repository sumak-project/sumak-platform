package ec.gob.sumak.notification.domain;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Approved, versioned message template of one channel and language. Only variables declared in the
 * body as {@code {{name}}} are accepted: arbitrary text is never sent (docs/10_Datos, rule "Validar
 * variables y privacidad").
 */
public record MessageTemplate(
    UUID id, String code, String language, int version, String title, String body) {
  private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-z][a-z0-9_]{0,31})}}");

  /** Names of the variables the template declares, in order of first appearance. */
  public Set<String> declaredVariables() {
    Set<String> names = new LinkedHashSet<>();
    for (String text : new String[] {title, body}) {
      Matcher matcher = PLACEHOLDER.matcher(text);
      while (matcher.find()) {
        names.add(matcher.group(1));
      }
    }
    return names;
  }

  /** Rejects variables the template does not declare. */
  public void requireAllowed(Map<String, String> variables) {
    Set<String> declared = declaredVariables();
    for (String name : variables.keySet()) {
      if (!declared.contains(name)) {
        throw new IllegalArgumentException("variable is not declared by the template");
      }
    }
  }

  public String renderTitle(Map<String, String> variables) {
    return render(title, variables);
  }

  public String renderBody(Map<String, String> variables) {
    return render(body, variables);
  }

  /** Renders any template text; a declared variable that was not supplied renders empty. */
  public static String render(String text, Map<String, String> variables) {
    Matcher matcher = PLACEHOLDER.matcher(text);
    StringBuilder out = new StringBuilder();
    while (matcher.find()) {
      matcher.appendReplacement(
          out, Matcher.quoteReplacement(variables.getOrDefault(matcher.group(1), "")));
    }
    matcher.appendTail(out);
    return out.toString();
  }
}
