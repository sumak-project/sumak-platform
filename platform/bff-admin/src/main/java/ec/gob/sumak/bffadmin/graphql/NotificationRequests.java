package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.contracts.notification.v1.CreateTelegramLinkRequest;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import java.util.regex.Pattern;

/**
 * Translates the verified caller and GraphQL arguments into notification-svc requests. The
 * recipient is the {@code sub} of the verified token and the display name comes from its name
 * claims only; {@code preferred_username} is a national id and is never used.
 */
final class NotificationRequests {
  private static final int MAX_NAME = 64;
  private static final String FALLBACK_NAME = "usuario";
  private static final Pattern NOT_ALLOWED = Pattern.compile("[^\\p{L}\\p{N}.,'-]");
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");

  private NotificationRequests() {}

  static GetTelegramLinkStatusRequest.Builder status(CallContext caller) {
    return GetTelegramLinkStatusRequest.newBuilder().setRecipientRef(recipient(caller));
  }

  static CreateTelegramLinkRequest.Builder create(CallContext caller, String commandId) {
    return CreateTelegramLinkRequest.newBuilder()
        .setRecipientRef(recipient(caller))
        .setDisplayName(displayName(caller))
        .setCommandId(Wire.uuid(commandId));
  }

  /** A subject that is not a UUID cannot be a notification recipient. */
  private static String recipient(CallContext caller) {
    String subject = caller.claim("sub");
    return Wire.uuid(subject == null ? "" : subject);
  }

  /** First name from {@code given_name}, else the first word of {@code name}, else a fallback. */
  static String displayName(CallContext caller) {
    for (String claim : new String[] {"given_name", "name"}) {
      String name = firstWord(caller.claim(claim));
      if (!name.isEmpty()) {
        return name;
      }
    }
    return FALLBACK_NAME;
  }

  private static String firstWord(String text) {
    if (text == null) {
      return "";
    }
    for (String word : WHITESPACE.split(text.strip())) {
      String clean = NOT_ALLOWED.matcher(word).replaceAll("");
      if (!clean.isEmpty()) {
        return clean.length() > MAX_NAME ? clean.substring(0, MAX_NAME) : clean;
      }
    }
    return "";
  }
}
