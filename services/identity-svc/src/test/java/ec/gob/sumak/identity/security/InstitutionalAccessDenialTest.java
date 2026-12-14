package ec.gob.sumak.identity.security;

import static ec.gob.sumak.identity.application.InstitutionalFakes.NOW;
import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.AccountStatus.PENDING;
import static ec.gob.sumak.identity.domain.AccountStatus.SUSPENDED;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesCommand;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.InstitutionalUsersQuery;
import ec.gob.sumak.identity.application.RoleScope;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Security gate for role assignment and institutional reads (SCRUM-68), no AWS or real PII.
 * Authentication has no adapter yet, so the actor id is taken as already authenticated.
 */
class InstitutionalAccessDenialTest {

  private final InstitutionalFakes fakes = new InstitutionalFakes();

  @Test
  void onlyAnActiveSuperAdministratorMayAssignRoles() {
    var service = fakes.assignService();
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var grant = new RoleScope(SUPER_ADMINISTRATOR, InstitutionalScope.parse("GLOBAL"), null, null);

    for (UUID actor : nonAdministrators()) {
      assertThatThrownBy(
              () ->
                  service.assign(
                      new AssignInstitutionalRolesCommand(
                          actor, target, List.of(grant), 1, UUID.randomUUID())))
          .isInstanceOf(AuthorizationDeniedException.class);
    }
    // self-escalation of a lower role
    UUID operator =
        fakes.accounts.add(
            ACTIVE, 1, assignment(InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR));
    assertThatThrownBy(
            () ->
                service.assign(
                    new AssignInstitutionalRolesCommand(
                        operator, operator, List.of(grant), 1, UUID.randomUUID())))
        .isInstanceOf(AuthorizationDeniedException.class);

    assertThat(fakes.accounts.expectedVersions).isEmpty();
    assertThat(fakes.receipts.queries).isZero();
    assertThat(fakes.events).isEmpty();
    assertThat(fakes.securityEvents).isEmpty();
  }

  @Test
  void deniedActorLearnsNothingAboutAnUnknownTarget() {
    var command =
        new AssignInstitutionalRolesCommand(
            UUID.randomUUID(), UUID.randomUUID(), List.of(), 0, UUID.randomUUID());

    assertThatThrownBy(() -> fakes.assignService().assign(command))
        .isInstanceOf(AuthorizationDeniedException.class);
  }

  @Test
  void replayByAnActorWhoLostTheRoleIsDenied() {
    var service = fakes.assignService();
    UUID admin = fakes.accounts.add(ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var command =
        new AssignInstitutionalRolesCommand(admin, target, List.of(), 1, UUID.randomUUID());
    service.assign(command);
    fakes.accounts.put(admin, IdentityChannel.STAFF, ACTIVE, 1, List.of());

    assertThatThrownBy(() -> service.assign(command))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertThat(fakes.accounts.expectedVersions).hasSize(1);
  }

  @Test
  void onlyAnActiveSuperAdministratorMayListAccounts() {
    var service = fakes.listService();

    for (UUID actor : nonAdministrators()) {
      assertThatThrownBy(
              () -> service.list(new InstitutionalUsersQuery(actor, null, null, null, 10)))
          .isInstanceOf(AuthorizationDeniedException.class);
    }
    // authorization precedes cursor validation
    assertThatThrownBy(
            () ->
                service.list(new InstitutionalUsersQuery(UUID.randomUUID(), null, null, "!!!", 10)))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertThat(fakes.directoryCalls).isZero();
  }

  @Test
  void ownIdentityRequiresAnActiveStaffAccount() {
    var service = fakes.myAdminIdentityService();
    UUID citizen = UUID.randomUUID();
    fakes.accounts.put(citizen, IdentityChannel.CITIZEN, ACTIVE, 0, List.of());

    for (UUID actor :
        List.of(
            UUID.randomUUID(),
            fakes.accounts.add(PENDING, 0, assignment(SUPER_ADMINISTRATOR)),
            fakes.accounts.add(SUSPENDED, 0, assignment(SUPER_ADMINISTRATOR)),
            citizen)) {
      assertThatThrownBy(() -> service.get(actor)).isInstanceOf(AuthorizationDeniedException.class);
    }
  }

  private List<UUID> nonAdministrators() {
    var actors = new ArrayList<UUID>();
    actors.add(UUID.randomUUID());
    actors.add(fakes.accounts.add(ACTIVE, 0));
    // A citizen-channel identity is authenticated but is not an institutional principal.
    UUID citizen = UUID.randomUUID();
    fakes.accounts.put(citizen, IdentityChannel.CITIZEN, ACTIVE, 0, List.of());
    actors.add(citizen);
    for (var role : InstitutionalRole.values()) {
      if (role != SUPER_ADMINISTRATOR) {
        actors.add(fakes.accounts.add(ACTIVE, 0, assignment(role)));
      }
    }
    actors.add(fakes.accounts.add(PENDING, 0, assignment(SUPER_ADMINISTRATOR)));
    actors.add(fakes.accounts.add(SUSPENDED, 0, assignment(SUPER_ADMINISTRATOR)));
    actors.add(
        fakes.accounts.add(
            ACTIVE, 0, assignment(SUPER_ADMINISTRATOR, NOW.plusSeconds(1), null, null)));
    actors.add(
        fakes.accounts.add(
            ACTIVE, 0, assignment(SUPER_ADMINISTRATOR, NOW.minusSeconds(60), NOW, null)));
    actors.add(
        fakes.accounts.add(
            ACTIVE, 0, assignment(SUPER_ADMINISTRATOR, NOW.minusSeconds(60), null, NOW)));
    return actors;
  }
}
