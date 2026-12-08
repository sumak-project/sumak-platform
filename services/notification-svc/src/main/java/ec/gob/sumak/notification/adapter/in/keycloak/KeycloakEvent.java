package ec.gob.sumak.notification.adapter.in.keycloak;

/**
 * The Keycloak fields that matter: type (LOGIN or LOGOUT), epoch millis, user id and, for a LOGOUT,
 * whether the single-session authenticator ended that session because the user signed in elsewhere
 * (event detail {@code reason=session_replaced}, SCRUM-261).
 */
record KeycloakEvent(String type, long timeMillis, String userId, boolean sessionReplaced) {
  KeycloakEvent(String type, long timeMillis, String userId) {
    this(type, timeMillis, userId, false);
  }
}
