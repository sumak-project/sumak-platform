package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdempotencyKey;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Idempotency for LinkInstitutionalUser (unit, in-memory fakes). The key is actor + operation +
 * commandId; the same SHA-256 request digest returns the original result and a different one
 * conflicts. Atomicity of effect and record is proven on PostgreSQL by {@code
 * IdentityIdempotencyAtomicityIT}.
 */
class LinkInstitutionalUserIdempotencyTest {

  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "synthetic-staff-123";
  private static final String OTHER_SUBJECT = "synthetic-staff-456";

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private LinkInstitutionalUserService service;
  private UUID admin;

  @BeforeEach
  void setUp() {
    admin = fakes.accounts.add(AccountStatus.ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");
    fakes.staffDirectory.provision(ISSUER, OTHER_SUBJECT, "staff-ref-2");
    service = fakes.linkService();
  }

  @Test
  void keyIsActorOperationAndCommandId() {
    UUID commandId = UUID.randomUUID();

    service.link(command(commandId));

    assertThat(fakes.receipts.results)
        .containsOnlyKeys(new IdempotencyKey(admin.toString(), "LinkInstitutionalUser", commandId));
  }

  @Test
  void replayReturnsTheOriginalResultWithoutExtraWrites() {
    var command = command(UUID.randomUUID());
    var first = service.link(command);
    int directoryCalls = fakes.staffDirectory.calls;
    // the directory no longer knows the subject: a replay must not depend on it
    fakes.staffDirectory.clear();

    var replay = service.link(command);

    assertThat(replay).isEqualTo(first);
    assertThat(fakes.staffDirectory.calls).isEqualTo(directoryCalls);
    assertSingleEffect();
  }

  @Test
  void replayReturnsTheOriginalResultAfterActivationAndRoleReplacement() {
    var command = command(UUID.randomUUID());
    var first = service.link(command);
    var account = fakes.accounts.get(first.accountRef());
    account.activate();
    fakes.accounts.save(account, 1);
    fakes
        .assignService()
        .assign(
            new AssignInstitutionalRolesCommand(
                admin,
                first.accountRef(),
                List.of(
                    new RoleScope(
                        INCIDENTS_AND_COMPLAINTS_OPERATOR,
                        InstitutionalScope.parse("GEO:a"),
                        null,
                        null)),
                2,
                UUID.randomUUID()));
    int saves = fakes.accounts.expectedVersions.size();
    int events = fakes.events.size();
    int securityEvents = fakes.securityEvents.size();
    int receipts = fakes.receipts.results.size();

    var replay = service.link(command);

    assertThat(replay).isEqualTo(first);
    assertThat(replay.status()).isEqualTo(AccountStatus.PENDING);
    assertThat(replay.version()).isEqualTo(1);
    assertThat(fakes.accounts.expectedVersions).hasSize(saves);
    assertThat(fakes.events).hasSize(events);
    assertThat(fakes.securityEvents).hasSize(securityEvents);
    assertThat(fakes.receipts.results).hasSize(receipts);
    assertThat(fakes.personLinks.stored).hasSize(1);
    assertThat(fakes.accounts.get(first.accountRef()).version()).isEqualTo(3);
  }

  @Test
  void sameKeyWithDifferentRoleScopeSubjectOrIssuerConflicts() {
    UUID commandId = UUID.randomUUID();
    var first = service.link(command(commandId));
    var role = WORKS_AND_FINANCE_ADMINISTRATOR;

    for (var changed :
        List.of(
            command(commandId, ISSUER, SUBJECT, INCIDENTS_AND_COMPLAINTS_OPERATOR, "WORKS:w-1"),
            command(commandId, ISSUER, SUBJECT, role, "WORKS:w-2"),
            command(commandId, ISSUER, SUBJECT, role, "GEO:w-1"),
            command(commandId, ISSUER, OTHER_SUBJECT, role, "WORKS:w-1"),
            command(commandId, "https://other.example/oidc", SUBJECT, role, "WORKS:w-1"))) {
      assertThatThrownBy(() -> service.link(changed))
          .isInstanceOf(IdempotencyConflictException.class);
    }

    assertSingleEffect();
    assertThat(fakes.receipts.results.values().iterator().next().resourceRef())
        .isEqualTo(first.accountRef());
  }

  @Test
  void requestDigestIsLengthPrefixedSha256OfTheCanonicalRequest() {
    service.link(command(UUID.randomUUID()));

    String canonical =
        ISSUER.length()
            + ":"
            + ISSUER
            + SUBJECT.length()
            + ":"
            + SUBJECT
            + "WORKS_AND_FINANCE_ADMINISTRATOR|WORKS:w-1|0";
    assertThat(fakes.receipts.results.values().iterator().next().requestDigestSha256())
        .matches("[0-9a-f]{64}")
        .isEqualTo(sha256Hex(canonical));
  }

  @Test
  void movingCharactersBetweenIssuerAndSubjectChangesTheDigest() {
    fakes.staffDirectory.provision("issuer-ab", "c", "staff-ref-3");
    UUID commandId = UUID.randomUUID();
    var role = WORKS_AND_FINANCE_ADMINISTRATOR;
    service.link(command(commandId, "issuer-ab", "c", role, "GLOBAL"));

    assertThatThrownBy(() -> service.link(command(commandId, "issuer-a", "bc", role, "GLOBAL")))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void sameCommandIdFromAnotherActorIsANewCommandAndCannotRelink() {
    UUID commandId = UUID.randomUUID();
    service.link(command(commandId));
    UUID otherAdmin = fakes.accounts.add(AccountStatus.ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    var same =
        new LinkInstitutionalUserCommand(
            otherAdmin,
            ISSUER,
            SUBJECT,
            WORKS_AND_FINANCE_ADMINISTRATOR,
            InstitutionalScope.parse("WORKS:w-1"),
            0,
            commandId);

    assertThatThrownBy(() -> service.link(same)).hasMessage("identity is already linked");

    assertThat(fakes.personLinks.stored).hasSize(1);
    assertThat(fakes.events).hasSize(1);
  }

  private LinkInstitutionalUserCommand command(UUID commandId) {
    return command(commandId, ISSUER, SUBJECT, WORKS_AND_FINANCE_ADMINISTRATOR, "WORKS:w-1");
  }

  private LinkInstitutionalUserCommand command(
      UUID commandId, String issuer, String subject, InstitutionalRole role, String scope) {
    return new LinkInstitutionalUserCommand(
        admin, issuer, subject, role, InstitutionalScope.parse(scope), 0, commandId);
  }

  private void assertSingleEffect() {
    assertThat(fakes.accounts.expectedVersions).containsExactly(-1L);
    assertThat(fakes.personLinks.stored).hasSize(1);
    assertThat(fakes.securityEvents).hasSize(1);
    assertThat(fakes.events).hasSize(1);
    assertThat(fakes.receipts.results).hasSize(1);
  }

  private static String sha256Hex(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 unavailable", exception);
    }
  }
}
