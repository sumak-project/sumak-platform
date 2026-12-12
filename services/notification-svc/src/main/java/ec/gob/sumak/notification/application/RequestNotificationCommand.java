package ec.gob.sumak.notification.application;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Validated command of {@code requestTransactionalNotification}. Construction rejects anything
 * outside the contract so the use case never sees free text: template code, bounded variables.
 */
public record RequestNotificationCommand(
    String templateCode,
    UUID recipientRef,
    UUID eventRef,
    UUID commandId,
    Map<String, String> variables) {
  /** message_type is varchar(45) in the dictionary. */
  private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,44}");

  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,31}");
  static final int MAX_VARIABLES = 10;
  static final int MAX_VALUE_LENGTH = 120;

  public RequestNotificationCommand {
    if (templateCode == null || !CODE.matcher(templateCode).matches()) {
      throw new IllegalArgumentException("template_code is invalid");
    }
    if (recipientRef == null || eventRef == null || commandId == null) {
      throw new IllegalArgumentException("references must be present");
    }
    if (variables == null || variables.size() > MAX_VARIABLES) {
      throw new IllegalArgumentException("too many variables");
    }
    for (var variable : variables.entrySet()) {
      if (!NAME.matcher(variable.getKey()).matches()
          || variable.getValue() == null
          || variable.getValue().length() > MAX_VALUE_LENGTH
          || variable.getValue().chars().anyMatch(Character::isISOControl)) {
        throw new IllegalArgumentException("variable is invalid");
      }
    }
    variables = Map.copyOf(variables);
  }
}
