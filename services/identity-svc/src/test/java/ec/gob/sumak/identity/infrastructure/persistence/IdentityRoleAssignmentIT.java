package ec.gob.sumak.identity.infrastructure.persistence;

import static ec.gob.sumak.identity.domain.InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesCommand;
import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.InstitutionalUsersQuery;
import ec.gob.sumak.identity.application.ListInstitutionalUsersService;
import ec.gob.sumak.identity.application.RoleScope;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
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
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** SCRUM-68 — role replacement and staff directory on real PostgreSQL. Synthetic data only. */
@Testcontainers
class IdentityRoleAssignmentIT {
  private static final String BUDGET_SCOPE = "6f1f7a0e-3a55-4c1e-9d0a-5b6f0f3a2c11";
  private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static DataSource dataSource;

  // Lowest id, so that it sorts before every directory fixture.
  private final UUID admin = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private final UUID target = UUID.fromString("00000000-0000-0000-0000-000000000002");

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
    execute(
        "TRUNCATE TABLE idempotency_record, outbox_event, identity_security_event,"
            + " identity_account CASCADE");
    insert(admin, IdentityChannel.STAFF, AccountStatus.ACTIVE, role(SUPER_ADMINISTRATOR));
    insert(target, IdentityChannel.STAFF, AccountStatus.ACTIVE);
  }

  @Test
  void replacementRevokesOldRowsAndRegrantsTheSameRoleAndScope() throws SQLException {
    var service = assignService(null);
    var works = scope(WORKS_AND_FINANCE_ADMINISTRATOR, "WORKS:w-1");

    service.assign(command(1, works));
    service.assign(command(2, works, scope(INCIDENTS_AND_COMPLAINTS_OPERATOR, "GEO:a")));
    var last = service.assign(command(3, works));

    assertThat(last.version()).isEqualTo(4);
    assertThat(
            rows(
                "SELECT concat_ws('|', role_code, scope_type, scope_ref, count(*),"
                    + " count(*) FILTER (WHERE revoked_at IS NULL)) FROM role_assignment WHERE"
                    + " account_id = '"
                    + target
                    + "' GROUP BY role_code, scope_type, scope_ref ORDER BY role_code"))
        .containsExactly(
            "INCIDENTS_AND_COMPLAINTS_OPERATOR|GEO|a|1|0",
            "WORKS_AND_FINANCE_ADMINISTRATOR|WORKS|w-1|3|1");
    assertThat(load(target).activeAssignments(NOW)).containsExactlyElementsOf(last.roles());

    service.assign(command(4));
    assertThat(load(target).activeAssignments(NOW)).isEmpty();
    assertThat(load(target).version()).isEqualTo(5);
  }

  @Test
  void partialUniqueIndexRejectsASecondUnrevokedRowForTheSameRoleAndScope() throws SQLException {
    assignService(null).assign(command(1, scope(SUPER_ADMINISTRATOR, "GLOBAL")));

    assertThatThrownBy(
            () ->
                execute(
                    "INSERT INTO role_assignment (id, account_id, role_code, scope_type,"
                        + " scope_ref, valid_from, granted_by_ref) VALUES ('"
                        + UUID.randomUUID()
                        + "', '"
                        + target
                        + "', 'SUPER_ADMINISTRATOR', 'GLOBAL', 'GLOBAL', now(), 'synthetic')"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("uq_role_assignment_active");
  }

  @Test
  void scheduledAssignmentIsRevokedAsOfItsStartAndCanBeRegranted() throws SQLException {
    var service = assignService(null);
    var later =
        new RoleScope(
            SUPER_ADMINISTRATOR, InstitutionalScope.parse("GLOBAL"), NOW.plusSeconds(3600), null);

    service.assign(command(1, later));
    service.assign(command(2, later));

    assertThat(
            rows(
                "SELECT concat_ws('|', count(*), count(*) FILTER (WHERE revoked_at ="
                    + " valid_from), count(*) FILTER (WHERE revoked_at IS NULL)) FROM"
                    + " role_assignment WHERE account_id = '"
                    + target
                    + "'"))
        .containsExactly("2|1|1");
  }

  @Test
  void commitsSecurityEventOutboxFactAndReceiptTogether() throws SQLException {
    assignService(null)
        .assign(command(1, scope(WORKS_AND_FINANCE_ADMINISTRATOR, "BUDG:" + BUDGET_SCOPE)));

    assertThat(
            rows(
                "SELECT concat_ws('|', event_type, schema_version, aggregate_ref,"
                    + " aggregate_version, aggregate_type, destination, state,"
                    + " jsonb_typeof(payload->'payload'->'authorizationVersion'),"
                    + " payload->'payload'->>'authorizationVersion',"
                    + " payload->'payload'->>'accountRef',"
                    + " payload->'payload'->>'affectedScopeRef') FROM outbox_event"))
        .containsExactly(
            "RoleAssignmentChanged|1|%s|2|identity_account|KAFKA|PENDING|string|2|%s|%s"
                .formatted(target, target, BUDGET_SCOPE));
    assertThat(
            rows("SELECT concat_ws('|', account_id, kind, outcome) FROM identity_security_event"))
        .containsExactly(target + "|ROLE_ASSIGNMENT_REPLACED|SUCCESS");
    assertThat(
            rows(
                "SELECT concat_ws('|', scope_key, operation, status, resource_ref) FROM"
                    + " idempotency_record"))
        .containsExactly(admin + "|AssignInstitutionalRoles|COMPLETED|" + target);
  }

  @Test
  void replayReturnsTheSameResultWithoutASecondEffect() throws SQLException {
    var service = assignService(null);
    var command =
        command(
            1,
            scope(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a"),
            scope(INCIDENTS_AND_COMPLAINTS_OPERATOR, "GEO:b"));

    var first = service.assign(command);
    var replay = service.assign(command);

    assertThat(replay).isEqualTo(first);
    assertThat(load(target).version()).isEqualTo(2);
    assertThat(count("role_assignment")).isEqualTo(3);
    assertThat(count("identity_security_event")).isEqualTo(1);
    assertThat(count("outbox_event")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(1);
  }

  @Test
  void staleVersionConflictsAndLeavesNoTrace() throws SQLException {
    var service = assignService(null);
    service.assign(command(1, scope(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a")));

    assertThatThrownBy(() -> service.assign(command(1)))
        .isInstanceOf(OptimisticConcurrencyException.class);

    assertThat(load(target).version()).isEqualTo(2);
    assertThat(load(target).activeAssignments(NOW)).hasSize(1);
    assertThat(count("identity_security_event")).isEqualTo(1);
    assertThat(count("outbox_event")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(1);
  }

  @Test
  void outboxFailureRollsBackRolesSecurityEventAndReceipt() throws SQLException {
    assignService(null).assign(command(1, scope(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a")));
    var before = load(target).assignments();
    IdentityEventOutbox failing =
        (eventId, type, schemaVersion, aggregateRef, aggregateVersion, occurredAt, payload) -> {
          throw new IllegalStateException("synthetic outbox failure");
        };
    var command = command(2);

    assertThatThrownBy(() -> assignService(failing).assign(command))
        .hasMessage("synthetic outbox failure");

    assertThat(load(target).version()).isEqualTo(2);
    assertThat(load(target).assignments()).isEqualTo(before);
    assertThat(count("identity_security_event")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(1);
    // the rolled-back command key is free, so the same command succeeds later
    assertThat(assignService(null).assign(command).version()).isEqualTo(3);
  }

  @Test
  void directoryFiltersStaffByStatusAndRoleInForce() throws SQLException {
    var past = NOW.minusSeconds(60);
    UUID works = id("10");
    UUID expired = id("20");
    UUID revoked = id("30");
    UUID scheduled = id("40");
    UUID suspended = id("50");
    UUID pending = id("60");
    UUID citizen = id("70");
    var role = WORKS_AND_FINANCE_ADMINISTRATOR;
    insert(
        works,
        IdentityChannel.STAFF,
        AccountStatus.ACTIVE,
        role(role, past, NOW.plusSeconds(1), null));
    insert(expired, IdentityChannel.STAFF, AccountStatus.ACTIVE, role(role, past, NOW, null));
    insert(revoked, IdentityChannel.STAFF, AccountStatus.ACTIVE, role(role, past, null, NOW));
    insert(
        scheduled,
        IdentityChannel.STAFF,
        AccountStatus.ACTIVE,
        role(role, NOW.plusSeconds(1), null, null));
    insert(suspended, IdentityChannel.STAFF, AccountStatus.SUSPENDED, role(role));
    insert(pending, IdentityChannel.STAFF, AccountStatus.PENDING);
    insert(citizen, IdentityChannel.CITIZEN, AccountStatus.ACTIVE, role(role));

    assertThat(find(null, null, null, 100))
        .containsExactly(admin, target, works, expired, revoked, scheduled, suspended, pending);
    assertThat(find(AccountStatus.SUSPENDED, null, null, 100)).containsExactly(suspended);
    assertThat(find(AccountStatus.PENDING, null, null, 100)).containsExactly(pending);
    assertThat(find(null, role, null, 100)).containsExactly(works);
    assertThat(find(AccountStatus.ACTIVE, role, null, 100)).containsExactly(works);
    assertThat(find(AccountStatus.SUSPENDED, role, null, 100)).isEmpty();
    assertThat(find(null, SUPER_ADMINISTRATOR, null, 100)).containsExactly(admin);
    assertThat(find(AccountStatus.ACTIVE, null, works, 2)).containsExactly(expired, revoked);
  }

  @Test
  void keysetPagesFollowUnsignedDatabaseOrderWithoutGapsOrRepeats() {
    // High-bit ids sort last in PostgreSQL but first under java.util.UUID.compareTo.
    var expected =
        new ArrayList<>(
            List.of(
                admin,
                target,
                UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff"),
                UUID.fromString("80000000-0000-0000-0000-000000000000"),
                UUID.fromString("ffffffff-0000-0000-0000-000000000000")));
    for (int index = expected.size() - 1; index >= 2; index--) {
      insert(expected.get(index), IdentityChannel.STAFF, AccountStatus.ACTIVE);
    }
    var transaction = new JdbcIdentityTransaction(dataSource);
    var accounts = new JdbcIdentityAccountRepository(transaction);
    var service =
        new ListInstitutionalUsersService(
            accounts,
            new JdbcInstitutionalUserDirectory(transaction, accounts),
            transaction,
            Clock.fixed(NOW, ZoneOffset.UTC),
            InstitutionalFakes.passThroughTelemetry());

    var seen = new ArrayList<UUID>();
    var sizes = new ArrayList<Integer>();
    String cursor = null;
    boolean more;
    do {
      var page = service.list(new InstitutionalUsersQuery(admin, null, null, cursor, 2));
      page.edges().forEach(edge -> seen.add(edge.node().accountRef()));
      sizes.add(page.edges().size());
      cursor = page.endCursor();
      more = page.hasNextPage();
    } while (more && sizes.size() < 10);

    assertThat(sizes).containsExactly(2, 2, 1);
    assertThat(seen).containsExactlyElementsOf(expected);
  }

  private static UUID id(String prefix) {
    return UUID.fromString(prefix + "000000-0000-0000-0000-000000000000");
  }

  private static List<UUID> find(
      AccountStatus status, InstitutionalRole role, UUID after, int limit) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    var directory =
        new JdbcInstitutionalUserDirectory(
            transaction, new JdbcIdentityAccountRepository(transaction));
    return transaction.required(
        () ->
            directory.findStaff(status, role, NOW, after, limit).stream()
                .map(IdentityAccount::id)
                .toList());
  }

  private static IdentityAccount load(UUID id) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    var repository = new JdbcIdentityAccountRepository(transaction);
    return transaction.required(() -> repository.findById(id).orElseThrow());
  }

  private AssignInstitutionalRolesCommand command(long version, RoleScope... roles) {
    return new AssignInstitutionalRolesCommand(
        admin, target, List.of(roles), version, UUID.randomUUID());
  }

  private static RoleScope scope(InstitutionalRole role, String scope) {
    return new RoleScope(role, InstitutionalScope.parse(scope), null, null);
  }

  private static AssignInstitutionalRolesService assignService(IdentityEventOutbox outboxOverride) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    return new AssignInstitutionalRolesService(
        new JdbcIdentityAccountRepository(transaction),
        new JdbcCommandReceiptRepository(transaction),
        outboxOverride == null ? new JdbcIdentityEventOutbox(transaction) : outboxOverride,
        new JdbcIdentitySecurityEventLog(transaction),
        transaction,
        Clock.fixed(NOW, ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry(),
        new InstitutionalFakes.Sessions());
  }

  private static RoleAssignment role(InstitutionalRole role) {
    return role(role, NOW.minusSeconds(60), null, null);
  }

  private static RoleAssignment role(
      InstitutionalRole role, Instant from, Instant until, Instant revokedAt) {
    return new RoleAssignment(
        UUID.randomUUID(), role, "GLOBAL", "GLOBAL", from, until, revokedAt, "synthetic-granter");
  }

  private static void insert(
      UUID id, IdentityChannel channel, AccountStatus status, RoleAssignment... assignments) {
    var transaction = new JdbcIdentityTransaction(dataSource);
    var repository = new JdbcIdentityAccountRepository(transaction);
    var account =
        IdentityAccount.restore(
            id,
            new OidcIdentity("https://issuer.example", "synthetic-" + id),
            channel,
            status,
            IdentityAccount.INITIAL_VERSION,
            List.of(assignments));
    transaction.required(
        () -> {
          repository.save(account, -1);
          return null;
        });
  }

  private static void execute(String sql) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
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
