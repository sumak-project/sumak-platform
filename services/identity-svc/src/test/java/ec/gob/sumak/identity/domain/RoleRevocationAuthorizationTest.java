package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Security contract for revoking an assignment: that grant no longer authorizes. */
class RoleRevocationAuthorizationTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

  @Test
  void revokedRoleAssignmentImmediatelyDeniesScopedAuthorization() {
    var role = InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
    var assignmentId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    var assignment =
        new RoleAssignment(
            assignmentId,
            role,
            "municipality",
            "synthetic-mun-001",
            NOW.minusSeconds(60),
            null,
            null,
            "synthetic-granter-ref");
    var account =
        IdentityAccount.restore(
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
            new OidcIdentity("https://issuer.example/oidc", "synthetic-subject"),
            IdentityChannel.STAFF,
            AccountStatus.ACTIVE,
            7,
            List.of(assignment));

    assertThat(account.isAuthorized(role, "municipality", "synthetic-mun-001", NOW)).isTrue();
    account.revokeAssignment(assignmentId, NOW);

    assertThat(account.isAuthorized(role, "municipality", "synthetic-mun-001", NOW)).isFalse();
    assertThat(account.isAuthorized(role, "municipality", "synthetic-mun-001", NOW.plusSeconds(1)))
        .isFalse();
    assertThat(account.version()).isEqualTo(8);

    account.revokeAssignment(assignmentId, NOW.plusSeconds(1));
    assertThat(account.version()).isEqualTo(8);
  }
}
