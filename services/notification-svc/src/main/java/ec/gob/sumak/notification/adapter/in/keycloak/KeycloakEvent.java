package ec.gob.sumak.notification.adapter.in.keycloak;

/** The three Keycloak fields that matter: type (LOGIN or LOGOUT), epoch millis and user id. */
record KeycloakEvent(String type, long timeMillis, String userId) {}
