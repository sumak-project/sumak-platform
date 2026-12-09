package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.AuthenticatedCaller;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** SCRUM-63 — account lookup by (issuer, subject) through the runtime role. Synthetic data only. */
@Testcontainers
class IdentityOidcLookupIT {
  private static final String ISSUER = "https://issuer.example/realms/synthetic";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static IdentityDatabase database;

  private final JdbcIdentityTransaction transaction =
      new JdbcIdentityTransaction(database.runtimeDataSource());
  private final JdbcIdentityAccountRepository accounts =
      new JdbcIdentityAccountRepository(transaction);

  @BeforeAll
  static void prepare() throws IOException, InterruptedException {
    database = IdentityDatabase.prepare(POSTGRES);
  }

  @Test
  void findsTheAccountWithItsStateAndAssignments() {
    var role =
        new RoleAssignment(
            UUID.randomUUID(),
            InstitutionalRole.SUPER_ADMINISTRATOR,
            "GLOBAL",
            "GLOBAL",
            Instant.parse("2026-01-01T00:00:00Z"),
            null,
            null,
            "synthetic-granter");
    var saved = insert(AccountStatus.ACTIVE, IdentityChannel.STAFF, List.of(role));

    var found = find(saved.oidcIdentity()).orElseThrow();

    assertThat(found.id()).isEqualTo(saved.id());
    assertThat(found.oidcIdentity()).isEqualTo(saved.oidcIdentity());
    assertThat(found.channel()).isEqualTo(IdentityChannel.STAFF);
    assertThat(found.status()).isEqualTo(AccountStatus.ACTIVE);
    assertThat(found.version()).isEqualTo(saved.version());
    assertThat(found.assignments()).containsExactly(role);
  }

  @Test
  void matchesIssuerAndSubjectExactly() {
    var identity = insert(AccountStatus.ACTIVE, IdentityChannel.STAFF, List.of()).oidcIdentity();
    insert(AccountStatus.ACTIVE, IdentityChannel.STAFF, List.of());

    assertThat(find(new OidcIdentity(ISSUER + "/", identity.subject()))).isEmpty();
    assertThat(find(new OidcIdentity("https://other.example", identity.subject()))).isEmpty();
    assertThat(find(new OidcIdentity(ISSUER, identity.subject().toUpperCase()))).isEmpty();
    assertThat(find(new OidcIdentity(ISSUER, identity.subject() + " "))).isEmpty();
    assertThat(find(new OidcIdentity(ISSUER, "%"))).isEmpty();
    assertThat(find(new OidcIdentity(ISSUER, "' OR '1'='1"))).isEmpty();
  }

  @Test
  void requiresAnActiveTransaction() {
    assertThatThrownBy(() -> accounts.findByOidcIdentity(new OidcIdentity(ISSUER, "synthetic")))
        .isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @EnumSource(IdentityChannel.class)
  void authenticatesOnlyWhileTheStoredAccountIsActive(IdentityChannel channel) throws SQLException {
    var account = insert(AccountStatus.ACTIVE, channel, List.of());
    var rejections = new ArrayList<Reason>();
    var service =
        new AuthenticateCallerService(
            token -> account.oidcIdentity(), accounts, transaction, rejections::add);

    assertThat(service.authenticate("synthetic-token"))
        .isEqualTo(new AuthenticatedCaller(account.id(), channel));

    for (String status : List.of("SUSPENDED", "PENDING")) {
      database.executeAsAdmin(
          "UPDATE identity_account SET status = '"
              + status
              + "' WHERE id = '"
              + account.id()
              + "'");
      assertThatThrownBy(() -> service.authenticate("synthetic-token"))
          .isInstanceOf(AuthenticationFailedException.class);
    }
    assertThat(rejections)
        .containsExactly(Reason.ACCOUNT_NOT_AUTHORIZED, Reason.ACCOUNT_NOT_AUTHORIZED);
  }

  @Test
  void unknownSubjectIsRejectedAndNothingIsWritten() throws SQLException {
    long before = database.count("SELECT count(*) FROM identity_account");
    var rejections = new ArrayList<Reason>();
    var service =
        new AuthenticateCallerService(
            token -> new OidcIdentity(ISSUER, "synthetic-unknown"),
            accounts,
            transaction,
            rejections::add);

    assertThatThrownBy(() -> service.authenticate("synthetic-token"))
        .isInstanceOf(AuthenticationFailedException.class);

    assertThat(rejections).containsExactly(Reason.ACCOUNT_NOT_AUTHORIZED);
    assertThat(database.count("SELECT count(*) FROM identity_account")).isEqualTo(before);
  }

  private Optional<IdentityAccount> find(OidcIdentity identity) {
    return transaction.required(() -> accounts.findByOidcIdentity(identity));
  }

  private IdentityAccount insert(
      AccountStatus status, IdentityChannel channel, List<RoleAssignment> assignments) {
    var id = UUID.randomUUID();
    var account =
        IdentityAccount.restore(
            id,
            new OidcIdentity(ISSUER, "synthetic-" + id),
            channel,
            status,
            IdentityAccount.INITIAL_VERSION,
            assignments);
    transaction.required(
        () -> {
          accounts.save(account, -1);
          return null;
        });
    return account;
  }
}
