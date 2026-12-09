package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.LinkInstitutionalUserCommand;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdentityAlreadyLinkedException;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class IdentityIdempotencyAtomicityIT {
  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource =
        new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    Flyway flyway =
        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
    flyway.clean();
    assertThat(flyway.migrate().success).isTrue();
  }

  private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
  private static final String ISSUER = "https://issuer.example";
  private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-000000000001");

  @BeforeEach
  void seed() throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "TRUNCATE TABLE idempotency_record, outbox_event, identity_security_event,"
              + " identity_account CASCADE");
    }
    var transaction = new JdbcIdentityTransaction(dataSource);
    var accounts = new JdbcIdentityAccountRepository(transaction);
    var admin =
        IdentityAccount.restore(
            ADMIN,
            new OidcIdentity(ISSUER, "synthetic-admin"),
            IdentityChannel.STAFF,
            AccountStatus.ACTIVE,
            IdentityAccount.INITIAL_VERSION,
            List.of(
                new RoleAssignment(
                    UUID.randomUUID(),
                    InstitutionalRole.SUPER_ADMINISTRATOR,
                    "GLOBAL",
                    "GLOBAL",
                    NOW.minusSeconds(60),
                    null,
                    null,
                    "synthetic-granter")));
    transaction.required(
        () -> {
          accounts.save(admin, -1);
          return null;
        });
  }

  @Test
  void accountOutboxAndReceiptCommitTogetherAndReplayHasNoDuplicateEffect() throws SQLException {
    LinkInstitutionalUserService service = serviceWith(null);
    var command = command("staff-1", UUID.randomUUID());

    var first = service.link(command);
    var replay = service.link(command);

    assertThat(replay).isEqualTo(first);
    assertCounts(1);
    assertThat(
            rows(
                "SELECT concat_ws('|', scope_key, operation, status, resource_ref) FROM"
                    + " idempotency_record"))
        .containsExactly(ADMIN + "|LinkInstitutionalUser|COMPLETED|" + first.accountRef());
    assertThat(rows("SELECT request_digest FROM idempotency_record"))
        .singleElement()
        .asString()
        .matches("[0-9a-f]{64}");
    assertThat(
            rows(
                "SELECT concat_ws('|', event_type, aggregate_ref, aggregate_type, destination,"
                    + " state, attempts) FROM outbox_event"))
        .containsExactly(
            "IdentityLinked|%s|identity_account|KAFKA|PENDING|0".formatted(first.accountRef()));
  }

  @Test
  void commitsPersonLinkPendingRoleAndSecurityEventWithoutLeakingTheSubject() throws SQLException {
    var result = serviceWith(null).link(command("staff-1", UUID.randomUUID()));
    UUID accountRef = result.accountRef();

    assertThat(
            rows(
                "SELECT concat_ws('|', account_id, staff_directory_ref, proof_ref, method,"
                    + " registry_ref IS NULL, verified_at = '2026-11-26T11:59:00Z') FROM"
                    + " identity_person_link"))
        .containsExactly(accountRef + "|dir-1|proof-1|SYNTHETIC|t|t");
    assertThat(
            rows(
                "SELECT concat_ws('|', account_id, kind, outcome, coalesce(reason_code, '-'))"
                    + " FROM identity_security_event"))
        .containsExactly(accountRef + "|IDENTITY_LINKED|SUCCESS|-");
    assertThat(
            rows(
                "SELECT concat_ws('|', status, channel, row_version) FROM identity_account WHERE"
                    + " id = '"
                    + accountRef
                    + "'"))
        .containsExactly("PENDING|STAFF|1");
    assertThat(
            rows(
                "SELECT concat_ws('|', role_code, scope_type, scope_ref, granted_by_ref,"
                    + " revoked_at IS NULL) FROM role_assignment WHERE account_id = '"
                    + accountRef
                    + "'"))
        .containsExactly("WORKS_AND_FINANCE_ADMINISTRATOR|WORKS|w-1|" + ADMIN + "|t");
    assertThat(load(accountRef).activeAssignments(NOW)).isEmpty();
    assertThat(
            rows(
                "SELECT row_to_json(t)::text FROM identity_person_link t UNION ALL SELECT"
                    + " row_to_json(t)::text FROM identity_security_event t UNION ALL SELECT"
                    + " row_to_json(t)::text FROM outbox_event t UNION ALL SELECT"
                    + " row_to_json(t)::text FROM idempotency_record t"))
        .hasSize(4)
        .allSatisfy(row -> assertThat(row).doesNotContain("staff-1", ISSUER));
  }

  @Test
  void replayAfterActivationAndRoleReplacementReturnsTheOriginalResult() throws SQLException {
    var service = serviceWith(null);
    var command = command("staff-1", UUID.randomUUID());
    var first = service.link(command);
    var transaction = new JdbcIdentityTransaction(dataSource);
    var accounts = new JdbcIdentityAccountRepository(transaction);
    transaction.required(
        () -> {
          var account = accounts.findById(first.accountRef()).orElseThrow();
          account.activate();
          accounts.save(account, 1);
          account.replaceAssignments(List.of(), NOW);
          accounts.save(account, 2);
          return null;
        });

    var replay = service.link(command);

    assertThat(replay).isEqualTo(first);
    assertThat(load(first.accountRef()).version()).isEqualTo(3);
    assertCounts(1);
  }

  @Test
  void sameKeyWithDifferentDigestConflictsWithoutNewEffect() throws SQLException {
    LinkInstitutionalUserService service = serviceWith(null);
    UUID commandId = UUID.randomUUID();
    service.link(command("staff-1", commandId));

    assertThatThrownBy(() -> service.link(command("staff-2", commandId)))
        .isInstanceOf(IdempotencyConflictException.class);

    assertCounts(1);
  }

  @Test
  void duplicateIdentityAndDuplicateStaffDirectoryRefLeaveNoTrace() throws SQLException {
    var service = serviceWith(null);
    service.link(command("staff-1", UUID.randomUUID()));

    assertThatThrownBy(() -> service.link(command("staff-1", UUID.randomUUID())))
        .isInstanceOf(IdentityAlreadyLinkedException.class);
    // every "alias-" subject resolves to the directory entry of staff-1
    assertThatThrownBy(() -> service.link(command("alias-staff-1", UUID.randomUUID())))
        .isInstanceOf(IdentityAlreadyLinkedException.class);

    assertCounts(1);
  }

  @Test
  void unprovenSubjectPersistsNothing() throws SQLException {
    assertThatThrownBy(() -> serviceWith(null).link(command("unknown-subject", UUID.randomUUID())))
        .isInstanceOf(StaffSubjectNotProvisionedException.class);

    assertCounts(0);
  }

  @Test
  void downstreamFailureRollsBackEveryRowAndFreesTheCommandKey() throws SQLException {
    IdentityEventOutbox failure =
        (eventId,
            eventType,
            schemaVersion,
            aggregateRef,
            aggregateVersion,
            occurredAt,
            payload) -> {
          throw new IllegalStateException("synthetic outbox failure");
        };
    var command = command("staff-1", UUID.randomUUID());

    assertThatThrownBy(() -> serviceWith(failure).link(command))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("synthetic outbox failure");

    assertCounts(0);
    assertThat(serviceWith(null).link(command).version()).isEqualTo(1);
    assertCounts(1);
  }

  @Test
  void replayWithASubMicrosecondClockReturnsTheOriginalResult() {
    var service = serviceWith(null, NOW.plusNanos(123_456_789));
    var command = command("staff-1", UUID.randomUUID());

    var first = service.link(command);

    assertThat(service.link(command)).isEqualTo(first);
  }

  private static LinkInstitutionalUserCommand command(String subject, UUID commandId) {
    return new LinkInstitutionalUserCommand(
        ADMIN,
        ISSUER,
        subject,
        InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
        InstitutionalScope.parse("WORKS:w-1"),
        0,
        commandId);
  }

  private static LinkInstitutionalUserService serviceWith(IdentityEventOutbox outboxOverride) {
    return serviceWith(outboxOverride, NOW);
  }

  private static LinkInstitutionalUserService serviceWith(
      IdentityEventOutbox outboxOverride, Instant now) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    IdentityEventOutbox outbox =
        outboxOverride == null ? new JdbcIdentityEventOutbox(transaction) : outboxOverride;
    StaffDirectory directory =
        identity -> {
          String subject = identity.subject().replaceFirst("^alias-", "");
          return subject.startsWith("staff-")
              ? Optional.of(
                  new StaffSubjectProof(
                      "dir-" + subject.substring(6),
                      "proof-" + subject.substring(6),
                      "SYNTHETIC",
                      NOW.minusSeconds(60)))
              : Optional.empty();
        };
    return new LinkInstitutionalUserService(
        new JdbcIdentityAccountRepository(transaction),
        new JdbcIdentityPersonLinkRepository(transaction),
        directory,
        new JdbcCommandReceiptRepository(transaction),
        outbox,
        new JdbcIdentitySecurityEventLog(transaction),
        transaction,
        Clock.fixed(now, ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry());
  }

  private static IdentityAccount load(UUID id) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    var repository = new JdbcIdentityAccountRepository(transaction);
    return transaction.required(() -> repository.findById(id).orElseThrow());
  }

  /** Rows produced by linking; the seeded actor account and role are excluded. */
  private static void assertCounts(long links) throws SQLException {
    assertThat(count("identity_account")).isEqualTo(links + 1);
    assertThat(count("role_assignment")).isEqualTo(links + 1);
    assertThat(count("identity_person_link")).isEqualTo(links);
    assertThat(count("identity_security_event")).isEqualTo(links);
    assertThat(count("outbox_event")).isEqualTo(links);
    assertThat(count("idempotency_record")).isEqualTo(links);
  }

  private static List<String> rows(String sql) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        var result = statement.executeQuery(sql)) {
      var values = new ArrayList<String>();
      while (result.next()) {
        values.add(result.getString(1));
      }
      return values;
    }
  }

  private static long count(String table) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      try (var result = statement.executeQuery("SELECT count(*) FROM " + table)) {
        result.next();
        return result.getLong(1);
      }
    }
  }

  private record DriverManagerDataSource(String url, String username, String password)
      implements DataSource {
    @Override
    public Connection getConnection() throws SQLException {
      return DriverManager.getConnection(url, username, password);
    }

    @Override
    public Connection getConnection(String user, String pass) throws SQLException {
      return DriverManager.getConnection(url, user, pass);
    }

    @Override
    public PrintWriter getLogWriter() {
      return null;
    }

    @Override
    public void setLogWriter(PrintWriter out) {}

    @Override
    public void setLoginTimeout(int seconds) {}

    @Override
    public int getLoginTimeout() {
      return 0;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
      throw new SQLFeatureNotSupportedException();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
      throw new SQLException("not a wrapper");
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
      return false;
    }
  }
}
