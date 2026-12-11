package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.application.InstitutionalFakes.NOW;
import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MyAdminIdentityServiceTest {

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final MyAdminIdentityService service = fakes.myAdminIdentityService();

  @Test
  void superAdministratorGetsRolesIdentityActionsAndVersion() {
    var role = assignment(SUPER_ADMINISTRATOR);
    UUID id = fakes.accounts.add(ACTIVE, 6, role);

    var identity = service.get(id);

    assertThat(identity.accountRef()).isEqualTo(id);
    assertThat(identity.roles()).containsExactly(role);
    assertThat(identity.effectiveActions())
        .containsExactly(
            "identity.users.read",
            "identity.users.link",
            "identity.users.status.write",
            "identity.roles.assign");
    assertThat(identity.scopes()).containsExactly("GLOBAL");
    assertThat(identity.version()).isEqualTo(6);
    assertThat(fakes.accounts.expectedVersions).isEmpty();
  }

  @Test
  void otherRolesGetNoActionsAndScopesAreDistinctAndSorted() {
    UUID id =
        fakes.accounts.add(
            ACTIVE,
            1,
            scoped(WORKS_AND_FINANCE_ADMINISTRATOR, "WORKS", "b"),
            scoped(INCIDENTS_AND_COMPLAINTS_OPERATOR, "GEO", "a"),
            scoped(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO", "a"));

    var identity = service.get(id);

    assertThat(identity.roles()).hasSize(3);
    assertThat(identity.effectiveActions()).isEmpty();
    assertThat(identity.scopes()).containsExactly("GEO:a", "WORKS:b");
  }

  @Test
  void inactiveAssignmentsGrantNothing() {
    UUID id =
        fakes.accounts.add(
            ACTIVE,
            1,
            assignment(SUPER_ADMINISTRATOR, NOW.plusSeconds(1), null, null),
            assignment(SUPER_ADMINISTRATOR, NOW.minusSeconds(60), NOW, null),
            assignment(SUPER_ADMINISTRATOR, NOW.minusSeconds(60), null, NOW));

    var identity = service.get(id);

    assertThat(identity.roles()).isEqualTo(List.of());
    assertThat(identity.effectiveActions()).isEmpty();
    assertThat(identity.scopes()).isEmpty();
  }

  private static RoleAssignment scoped(InstitutionalRole role, String type, String ref) {
    return new RoleAssignment(
        UUID.randomUUID(), role, type, ref, NOW.minusSeconds(60), null, null, "granter-ref");
  }
}
