package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusCommand;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** SCRUM-61 — suspend/reactivate on real PostgreSQL. Synthetic data only. */
@Testcontainers
class IdentityAccountStatusIT {
  private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  private UUID admin;
  private UUID target;

  @BeforeAll
  static void migrate() {
    dataSource =
        new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    Flyway flyway =
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load();
    assertThat(flyway.migrate().success).isTrue();
  }

  @BeforeEach
  void seed() throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "TRUNCATE TABLE idempotency_record, outbox_event, identity_security_event,"
              + " identity_account CASCADE");
    }
    admin = UUID.randomUUID();
    target = UUID.randomUUID();
    var role =
        new RoleAssignment(
            UUID.randomUUID(),
            InstitutionalRole.SUPER_ADMINISTRATOR,
            "municipality",
            "mun-001",
            NOW.minusSeconds(60),
            null,
            null,
            "synthetic-granter");
    insert(admin, List.of(role));
    insert(target, List.of());
  }

  @Test
  void suspendThenReactivatePersistsAccountSecurityEventsAndStringVersionsInOutboxJson()
      throws SQLException {
    var service = service(null, null);

    service.setStatus(command(AccountStatus.SUSPENDED, "POLICY_REVIEW", 1));
    assertAccount("SUSPENDED", 2);
    service.setStatus(command(AccountStatus.ACTIVE, "REVIEW_CLOSED", 2));
    assertAccount("ACTIVE", 3);

    assertThat(
            rows(
                "SELECT concat_ws('|', account_id, kind, outcome, reason_code) FROM"
                    + " identity_security_event ORDER BY kind DESC"))
        .containsExactly(
            target + "|ACCOUNT_SUSPENDED|SUCCESS|POLICY_REVIEW",
            target + "|ACCOUNT_REACTIVATED|SUCCESS|REVIEW_CLOSED");
    assertThat(
            rows(
                "SELECT concat_ws('|', event_type, aggregate_ref, aggregate_version,"
                    + " jsonb_typeof(payload->'payload'->'authorizationVersion'),"
                    + " payload->'payload'->>'authorizationVersion',"
                    + " payload->'payload'->>'accountRef',"
                    + " payload->'payload'->>'status') FROM outbox_event"))
        .containsExactly("AccountSuspended|%s|2|string|2|%s|SUSPENDED".formatted(target, target));
    assertThat(
            rows(
                "SELECT concat_ws('|', scope_key, operation, status, resource_ref) FROM"
                    + " idempotency_record"))
        .hasSize(2)
        .containsOnly(admin + "|SetInstitutionalUserStatus|COMPLETED|" + target);
  }

  @Test
  void securityEventFailureRollsBackEverything() throws SQLException {
    IdentitySecurityEventLog failing =
        (eventId, accountId, kind, outcome, occurredAt, reasonCode) -> {
          throw new IllegalStateException("synthetic security event failure");
        };

    assertRollback(service(failing, null), "synthetic security event failure");
  }

  @Test
  void outboxFailureRollsBackAccountSecurityEventAndReceipt() throws SQLException {
    IdentityEventOutbox failing =
        (eventId, type, schemaVersion, aggregateRef, aggregateVersion, occurredAt, payload) -> {
          throw new IllegalStateException("synthetic outbox failure");
        };

    assertRollback(service(null, failing), "synthetic outbox failure");
  }

  @Test
  void replayReturnsSameResultWithoutSecondEffect() throws SQLException {
    var service = service(null, null);
    var command = command(AccountStatus.SUSPENDED, "POLICY_REVIEW", 1);

    var first = service.setStatus(command);
    var replay = service.setStatus(command);

    assertThat(replay).isEqualTo(first);
    assertAccount("SUSPENDED", 2);
    assertThat(count("identity_security_event")).isEqualTo(1);
    assertThat(count("outbox_event")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(1);
  }

  @Test
  void sessionsEndAfterTheCommitAndAReplayRetriesAFailedTermination() throws SQLException {
    var seenAtTermination = new ArrayList<String>();
    var failing = new AtomicBoolean(true);
    var service =
        service(
            null,
            null,
            identity -> {
              try {
                // a separate connection sees only committed state
                seenAtTermination.addAll(
                    rows(
                        "SELECT concat_ws('|', status, row_version) FROM identity_account WHERE"
                            + " id = '"
                            + target
                            + "'"));
              } catch (SQLException failure) {
                throw new IllegalStateException(failure);
              }
              if (failing.get()) {
                throw new ProviderSessionTerminationException();
              }
            });
    var command = command(AccountStatus.SUSPENDED, "POLICY_REVIEW", 1);

    assertThatThrownBy(() -> service.setStatus(command))
        .isInstanceOf(ProviderSessionTerminationException.class);
    assertAccount("SUSPENDED", 2);
    failing.set(false);
    assertThat(service.setStatus(command).version()).isEqualTo(2);

    assertThat(seenAtTermination).containsExactly("SUSPENDED|2", "SUSPENDED|2");
    assertAccount("SUSPENDED", 2);
    assertThat(count("identity_security_event")).isEqualTo(1);
    assertThat(count("outbox_event")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(1);
  }

  private void assertRollback(SetInstitutionalUserStatusService failing, String message)
      throws SQLException {
    var command = command(AccountStatus.SUSPENDED, "POLICY_REVIEW", 1);

    assertThatThrownBy(() -> failing.setStatus(command)).hasMessage(message);

    assertAccount("ACTIVE", 1);
    assertThat(count("identity_security_event")).isZero();
    assertThat(count("outbox_event")).isZero();
    assertThat(count("idempotency_record")).isZero();

    // the rolled-back command key is free, so the same command succeeds later
    assertThat(service(null, null).setStatus(command).version()).isEqualTo(2);
  }

  private SetInstitutionalUserStatusCommand command(
      AccountStatus status, String reasonCode, long version) {
    return new SetInstitutionalUserStatusCommand(
        admin, target, status, reasonCode, version, UUID.randomUUID());
  }

  private static SetInstitutionalUserStatusService service(
      IdentitySecurityEventLog logOverride, IdentityEventOutbox outboxOverride) {
    return service(logOverride, outboxOverride, new InstitutionalFakes.Sessions());
  }

  private static SetInstitutionalUserStatusService service(
      IdentitySecurityEventLog logOverride,
      IdentityEventOutbox outboxOverride,
      IdentityProviderSessions sessions) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    return new SetInstitutionalUserStatusService(
        new JdbcIdentityAccountRepository(transaction),
        new JdbcCommandReceiptRepository(transaction),
        outboxOverride == null ? new JdbcIdentityEventOutbox(transaction) : outboxOverride,
        logOverride == null ? new JdbcIdentitySecurityEventLog(transaction) : logOverride,
        transaction,
        Clock.fixed(NOW, ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry(),
        sessions);
  }

  private static void insert(UUID id, List<RoleAssignment> assignments) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    var repository = new JdbcIdentityAccountRepository(transaction);
    var account =
        IdentityAccount.restore(
            id,
            new OidcIdentity("https://issuer.example", "synthetic-" + id),
            IdentityChannel.STAFF,
            AccountStatus.ACTIVE,
            IdentityAccount.INITIAL_VERSION,
            assignments);
    transaction.required(
        () -> {
          repository.save(account, -1);
          return null;
        });
  }

  private void assertAccount(String status, long version) throws SQLException {
    assertThat(
            rows(
                "SELECT concat_ws('|', status, row_version) FROM identity_account WHERE id = '"
                    + target
                    + "'"))
        .containsExactly(status + "|" + version);
  }

  private static long count(String table) throws SQLException {
    return Long.parseLong(rows("SELECT count(*) FROM " + table).get(0));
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
