package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.ImportPreRegisteredStaffService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.PreRegistrationSummary;
import ec.gob.sumak.identity.application.StaffReference;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Integration gate: pre-registered staff accounts (no OIDC subject) against PostgreSQL. */
@Testcontainers
class IdentityPreRegisteredAccountIT {

  private static final String CHECK_VIOLATION = "23514";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static IdentityDatabase database;

  private JdbcIdentityTransaction transaction;
  private JdbcIdentityAccountRepository accounts;
  private JdbcIdentityPersonLinkRepository links;

  @BeforeAll
  static void migrate() throws Exception {
    database = IdentityDatabase.prepare(POSTGRES);
  }

  @BeforeEach
  void connect() throws SQLException {
    database.executeAsAdmin("TRUNCATE TABLE identity_account CASCADE");
    transaction = new JdbcIdentityTransaction(database.runtimeDataSource());
    accounts = new JdbcIdentityAccountRepository(transaction);
    links = new JdbcIdentityPersonLinkRepository(transaction);
  }

  @Test
  void preRegisteredAccountRoundTripsWithNullIssuerAndSubject() throws SQLException {
    var id = UUID.randomUUID();
    transaction.required(
        () -> {
          accounts.save(IdentityAccount.preRegister(id), -1);
          return null;
        });

    assertThat(
            database.select(
                "SELECT concat_ws('|', issuer IS NULL, subject IS NULL, status, channel,"
                    + " row_version) FROM identity_account"))
        .containsExactly("t|t|PRE_REGISTERED|STAFF|1");

    var reloaded = transaction.required(() -> accounts.findById(id)).orElseThrow();
    assertThat(reloaded.status()).isEqualTo(AccountStatus.PRE_REGISTERED);
    assertThat(reloaded.channel()).isEqualTo(IdentityChannel.STAFF);
    assertThat(reloaded.hasOidcIdentity()).isFalse();
    assertThat(reloaded.version()).isEqualTo(1);
    assertThat(reloaded.assignments()).isEmpty();
  }

  @Test
  void checkRejectsANonPreRegisteredRowWithoutSubject() {
    assertThatThrownBy(
            () ->
                database.execute(
                    "INSERT INTO identity_account (id, issuer, subject, channel, status,"
                        + " row_version) VALUES (gen_random_uuid(), NULL, NULL, 'STAFF',"
                        + " 'PENDING', 1)"))
        .isInstanceOfSatisfying(
            SQLException.class,
            failure -> {
              assertThat(failure.getSQLState()).isEqualTo(CHECK_VIOLATION);
              assertThat(failure.getMessage()).contains("ck_identity_account_subject_required");
            });
    assertThatThrownBy(
            () ->
                database.execute(
                    "INSERT INTO identity_account (id, issuer, subject, channel, status,"
                        + " row_version) VALUES (gen_random_uuid(), 'https://i.example', NULL,"
                        + " 'STAFF', 'ACTIVE', 1)"))
        .isInstanceOf(SQLException.class);
  }

  @Test
  void twoPreRegisteredAccountsCoexist() throws SQLException {
    transaction.required(
        () -> {
          accounts.save(IdentityAccount.preRegister(UUID.randomUUID()), -1);
          accounts.save(IdentityAccount.preRegister(UUID.randomUUID()), -1);
          return null;
        });

    assertThat(database.count("SELECT count(*) FROM identity_account WHERE subject IS NULL"))
        .isEqualTo(2);
  }

  @Test
  void importIsIdempotentAgainstTheRealDatabase() throws SQLException {
    var nationalIds = IntStream.range(0, 30).mapToObj(i -> String.format("99%08d", i)).toList();
    var service = importService(nationalIds);

    assertThat(service.importAll()).isEqualTo(new PreRegistrationSummary(30, 30, 0));
    assertThat(service.importAll()).isEqualTo(new PreRegistrationSummary(30, 0, 30));

    assertThat(database.count("SELECT count(*) FROM identity_account")).isEqualTo(30);
    assertThat(database.count("SELECT count(*) FROM identity_person_link")).isEqualTo(30);
    assertThat(database.count("SELECT count(*) FROM identity_account WHERE subject IS NULL"))
        .isEqualTo(30);
    assertThat(
            database.count(
                "SELECT count(*) FROM identity_person_link WHERE staff_directory_ref ~"
                    + " '^gad:[0-9a-f]{64}$'"))
        .isEqualTo(30);
  }

  private ImportPreRegisteredStaffService importService(List<String> nationalIds) {
    return new ImportPreRegisteredStaffService(
        () -> nationalIds,
        new StaffReference(new byte[24]),
        accounts,
        links,
        new JdbcIdentitySecurityEventLog(transaction),
        transaction,
        Clock.fixed(InstitutionalFakes.NOW, ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry());
  }
}
