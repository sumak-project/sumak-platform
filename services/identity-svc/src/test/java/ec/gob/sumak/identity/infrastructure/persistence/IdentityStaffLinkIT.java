package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Integration gate: the staff link repository against PostgreSQL, run as the runtime role. */
@Testcontainers
class IdentityStaffLinkIT {

  private static final String UNIQUE_VIOLATION = "23505";
  private static final String DIRECTORY_REF = "synthetic-directory-ref";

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
  void storesTheProofAndFindsTheLinkByDirectoryReference() throws SQLException {
    assertThat(exists(DIRECTORY_REF)).isFalse();

    var account = link("synthetic-subject", DIRECTORY_REF);

    assertThat(exists(DIRECTORY_REF)).isTrue();
    assertThat(exists("synthetic-other-ref")).isFalse();
    assertThat(
            database.select(
                "SELECT concat_ws('|', account_id, staff_directory_ref, proof_ref, method,"
                    + " verified_at = '2026-11-26T12:00:00Z', registry_ref IS NULL)"
                    + " FROM identity_person_link"))
        .containsExactly(account + "|" + DIRECTORY_REF + "|synthetic-proof-ref|SYNTHETIC|t|t");
  }

  @Test
  void secondLinkOfADirectoryReferenceIsRejectedAndRollsBackItsAccount() throws SQLException {
    var first = link("synthetic-subject", DIRECTORY_REF);

    assertThatThrownBy(() -> link("synthetic-second-subject", DIRECTORY_REF))
        .isInstanceOf(IllegalStateException.class)
        .cause()
        .isInstanceOfSatisfying(
            SQLException.class,
            failure -> {
              assertThat(failure.getSQLState()).isEqualTo(UNIQUE_VIOLATION);
              assertThat(failure.getMessage()).contains("uq_identity_person_link_staff");
            });

    assertThat(database.select("SELECT id::text FROM identity_account"))
        .containsExactly(first.toString());
    assertThat(database.count("SELECT count(*) FROM identity_person_link")).isEqualTo(1);
  }

  private boolean exists(String directoryRef) {
    return transaction.required(() -> links.existsByStaffDirectoryRef(directoryRef));
  }

  private UUID link(String subject, String directoryRef) {
    var id = UUID.randomUUID();
    var proof =
        new StaffSubjectProof(
            directoryRef,
            "synthetic-proof-ref",
            "SYNTHETIC",
            Instant.parse("2026-11-26T12:00:00Z"));
    return transaction.required(
        () -> {
          accounts.save(
              IdentityAccount.linkInstitutional(
                  id, new OidcIdentity("https://issuer.example", subject)),
              -1);
          links.addStaffLink(id, proof);
          return id;
        });
  }
}
