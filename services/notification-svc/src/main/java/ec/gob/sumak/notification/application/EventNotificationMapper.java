package ec.gob.sumak.notification.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Maps a domain event to a notification plan. Pure and deterministic. Recipient rules:
 *
 * <ul>
 *   <li>identity events: {@code payload.accountRef}, else the aggregate reference;
 *   <li>citizen-profile events: {@code payload.accountRef} when the producer sends it, else {@code
 *       payload.citizenRef}, else the aggregate reference (today the profile id, see README);
 *   <li>{@code ConfigurationRulePublished}: broadcast;
 *   <li>{@code IncidentStatusChanged}: {@code payload.recipientRef}, required (the aggregate is the
 *       incident, never a recipient);
 *   <li>Keycloak login/logout/replaced session: the aggregate reference is the Keycloak user id.
 * </ul>
 */
public final class EventNotificationMapper {
  public static final String IDENTITY_LINKED = "IdentityLinked";
  public static final String ROLE_ASSIGNMENT_CHANGED = "RoleAssignmentChanged";
  public static final String ACCOUNT_SUSPENDED = "AccountSuspended";
  public static final String PROFILE_COMPLETED = "CitizenProfileCompleted";
  public static final String PROFILE_UPDATED = "CitizenProfileUpdated";
  public static final String CONSENT_CHANGED = "ConsentChanged";
  public static final String CONFIG_RULE_PUBLISHED = "ConfigurationRulePublished";
  public static final String LOGIN = "KeycloakLogin";
  public static final String LOGOUT = "KeycloakLogout";

  /** A LOGOUT ended by the single-session authenticator because of a newer sign-in (SCRUM-261). */
  public static final String SESSION_REPLACED = "KeycloakSessionReplaced";

  public static final String INCIDENT_STATUS_CHANGED = "IncidentStatusChanged";

  /** Event types this service turns into notifications. */
  public static final java.util.Set<String> SUPPORTED =
      java.util.Set.of(
          IDENTITY_LINKED,
          ROLE_ASSIGNMENT_CHANGED,
          ACCOUNT_SUSPENDED,
          PROFILE_COMPLETED,
          PROFILE_UPDATED,
          CONSENT_CHANGED,
          CONFIG_RULE_PUBLISHED,
          LOGIN,
          LOGOUT,
          SESSION_REPLACED,
          INCIDENT_STATUS_CHANGED);

  public Optional<NotificationPlan> map(DomainEvent event) {
    var occurred = Map.of("occurred_at", event.occurredAt().toString());
    return switch (event.eventType()) {
      case IDENTITY_LINKED -> person("IDENTITY_LINKED", event, occurred);
      case ROLE_ASSIGNMENT_CHANGED -> person("ROLE_ASSIGNMENT_CHANGED", event, occurred);
      case ACCOUNT_SUSPENDED ->
          person("ACCOUNT_SUSPENDED", event, with(occurred, "status", event, "status"));
      case PROFILE_COMPLETED ->
          person("PROFILE_COMPLETED", event, with(occurred, "status", event, "status"));
      case PROFILE_UPDATED -> person("PROFILE_UPDATED", event, occurred);
      case CONSENT_CHANGED -> person("CONSENT_CHANGED", event, occurred);
      case LOGIN -> person("LOGIN_SUCCEEDED", event, occurred);
      case LOGOUT -> person("LOGOUT_SUCCEEDED", event, occurred);
      case SESSION_REPLACED -> person("SESSION_REPLACED", event, occurred);
      case INCIDENT_STATUS_CHANGED ->
          Optional.of(
              new NotificationPlan(
                  "INCIDENT_STATUS_CHANGED",
                  UUID.fromString(required(event, "recipientRef")),
                  with(occurred, "status", event, "status")));
      case CONFIG_RULE_PUBLISHED -> {
        var variables = new LinkedHashMap<String, String>();
        variables.put("rule_code", required(event, "ruleCode"));
        variables.put("rule_version", required(event, "version"));
        variables.put("effective_from", required(event, "effectiveFrom"));
        yield Optional.of(new NotificationPlan("CONFIG_RULE_PUBLISHED", null, variables));
      }
      default -> Optional.empty();
    };
  }

  private static Optional<NotificationPlan> person(
      String template, DomainEvent event, Map<String, String> variables) {
    UUID recipient = recipient(event);
    return Optional.of(new NotificationPlan(template, recipient, variables));
  }

  static UUID recipient(DomainEvent event) {
    for (String field : new String[] {"accountRef", "citizenRef"}) {
      String value = event.payload().get(field);
      if (value != null) {
        try {
          return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
          throw new IllegalArgumentException("recipient reference is not a UUID");
        }
      }
    }
    return event.aggregateRef();
  }

  private static Map<String, String> with(
      Map<String, String> base, String name, DomainEvent event, String field) {
    var variables = new LinkedHashMap<>(base);
    variables.put(name, required(event, field));
    return variables;
  }

  private static String required(DomainEvent event, String field) {
    String value = event.payload().get(field);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("payload field " + field + " is missing");
    }
    return value;
  }
}
