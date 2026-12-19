package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventNotificationMapperTest {
  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
  private final EventNotificationMapper mapper = new EventNotificationMapper();
  private final UUID aggregate = UUID.randomUUID();
  private final UUID account = UUID.randomUUID();

  private DomainEvent event(String type, UUID aggregateRef, Map<String, String> payload) {
    return new DomainEvent(UUID.randomUUID(), type, NOW, aggregateRef, payload);
  }

  @Test
  void identityEventsUseTheAccountReference() {
    var plan =
        mapper
            .map(event("IdentityLinked", aggregate, Map.of("accountRef", account.toString())))
            .orElseThrow();
    assertThat(plan.templateCode()).isEqualTo("IDENTITY_LINKED");
    assertThat(plan.recipientRef()).isEqualTo(account);
    assertThat(plan.variables()).containsOnlyKeys("occurred_at");
    assertThat(plan.isBroadcast()).isFalse();
  }

  @Test
  void roleAndSuspensionMapToTheirTemplates() {
    var roles = mapper.map(event("RoleAssignmentChanged", account, Map.of())).orElseThrow();
    assertThat(roles.templateCode()).isEqualTo("ROLE_ASSIGNMENT_CHANGED");
    assertThat(roles.recipientRef()).isEqualTo(account);
    var suspended =
        mapper.map(event("AccountSuspended", account, Map.of("status", "SUSPENDED"))).orElseThrow();
    assertThat(suspended.templateCode()).isEqualTo("ACCOUNT_SUSPENDED");
    assertThat(suspended.variables()).containsEntry("status", "SUSPENDED");
  }

  @Test
  void citizenEventsPreferAccountRefThenCitizenRefThenAggregate() {
    var viaAccount =
        mapper
            .map(event("ConsentChanged", aggregate, Map.of("accountRef", account.toString())))
            .orElseThrow();
    assertThat(viaAccount.recipientRef()).isEqualTo(account);
    var citizen = UUID.randomUUID();
    var viaCitizen =
        mapper
            .map(
                event("CitizenProfileUpdated", aggregate, Map.of("citizenRef", citizen.toString())))
            .orElseThrow();
    assertThat(viaCitizen.recipientRef()).isEqualTo(citizen);
    var viaAggregate =
        mapper.map(event("CitizenProfileCompleted", aggregate, Map.of("status", "ACTIVE")));
    assertThat(viaAggregate.orElseThrow().recipientRef()).isEqualTo(aggregate);
    assertThat(viaAggregate.orElseThrow().templateCode()).isEqualTo("PROFILE_COMPLETED");
  }

  @Test
  void configurationRuleIsABroadcastWithOnlyAllowlistedVariables() {
    var plan =
        mapper
            .map(
                event(
                    "ConfigurationRulePublished",
                    aggregate,
                    Map.of(
                        "ruleCode", "VOTING_WINDOW",
                        "version", "3",
                        "effectiveFrom", "2026-12-08T00:00:00Z")))
            .orElseThrow();
    assertThat(plan.isBroadcast()).isTrue();
    assertThat(plan.variables())
        .containsOnlyKeys("rule_code", "rule_version", "effective_from")
        .containsEntry("rule_version", "3");
  }

  @Test
  void keycloakEventsMapToLoginAndLogout() {
    assertThat(mapper.map(event("KeycloakLogin", account, Map.of())).orElseThrow().templateCode())
        .isEqualTo("LOGIN_SUCCEEDED");
    assertThat(mapper.map(event("KeycloakLogout", account, Map.of())).orElseThrow().templateCode())
        .isEqualTo("LOGOUT_SUCCEEDED");
  }

  @Test
  void aReplacedSessionMapsToItsOwnTemplateForTheUser() {
    var plan = mapper.map(event("KeycloakSessionReplaced", account, Map.of())).orElseThrow();
    assertThat(plan.templateCode()).isEqualTo("SESSION_REPLACED");
    assertThat(plan.recipientRef()).isEqualTo(account);
    assertThat(plan.variables()).containsOnlyKeys("occurred_at");
    assertThat(EventNotificationMapper.SUPPORTED).contains("KeycloakSessionReplaced");
  }

  @Test
  void unknownTypeHasNoPlanAndBadDataIsRejected() {
    assertThat(mapper.map(event("SomethingElse", account, Map.of()))).isEmpty();
    assertThatThrownBy(() -> mapper.map(event("ConfigurationRulePublished", account, Map.of())))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> mapper.map(event("IdentityLinked", account, Map.of("accountRef", "not-a-uuid"))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anIncidentStatusChangeWithoutRecipientIsNeverSentToTheAggregate() {
    assertThatThrownBy(
            () -> mapper.map(event("IncidentStatusChanged", account, Map.of("status", "ACCEPTED"))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void everySupportedTypeIsMapped() {
    for (String type : EventNotificationMapper.SUPPORTED) {
      var payload =
          Map.of(
              "status", "ACTIVE",
              "ruleCode", "R",
              "version", "1",
              "effectiveFrom", "2026-12-08T00:00:00Z",
              "recipientRef", account.toString());
      assertThat(mapper.map(event(type, account, payload))).as(type).isPresent();
    }
  }

  @Test
  void nameBasedUuidIsStableAndVersion5() {
    assertThat(NameBasedUuid.of("a"))
        .isEqualTo(NameBasedUuid.of("a"))
        .isNotEqualTo(NameBasedUuid.of("b"));
    assertThat(NameBasedUuid.of("a").version()).isEqualTo(8);
  }
}
