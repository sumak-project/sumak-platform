package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesCommand;
import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.InstitutionalUser;
import ec.gob.sumak.identity.application.LinkInstitutionalUserCommand;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.RoleScope;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusCommand;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.contract.AsyncApiContract;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integration and contract gate: the facts produced by the real use cases satisfy the AsyncAPI
 * package schemas, and a rolled-back change leaves no outbox row. Run as the runtime role.
 * Synthetic data only.
 */
@Testcontainers
@Timeout(120)
class IdentityOutboxFactsIT {

  private static final Instant NOW = Instant.parse("2026-11-26T12:00:00.123456Z");
  private static final String ISSUER = "https://issuer.example";
  private static final String SUBJECT = "synthetic-staff-subject";
  private static final String DIRECTORY_REF = "synthetic-directory-ref";
  private static final String PROOF_REF = "synthetic-proof-ref";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static IdentityDatabase database;

  private UUID admin;

  @BeforeAll
  static void migrate() throws Exception {
    database = IdentityDatabase.prepare(POSTGRES);
  }

  @BeforeEach
  void seed() throws SQLException {
    database.executeAsAdmin(
        "TRUNCATE TABLE idempotency_record, outbox_event, identity_security_event,"
            + " identity_account CASCADE");
    admin = UUID.randomUUID();
    var transaction = new JdbcIdentityTransaction(database.runtimeDataSource());
    var accounts = new JdbcIdentityAccountRepository(transaction);
    var role =
        new RoleAssignment(
            UUID.randomUUID(),
            InstitutionalRole.SUPER_ADMINISTRATOR,
            "GLOBAL",
            "GLOBAL",
            NOW.minusSeconds(60),
            null,
            null,
            "synthetic-granter");
    var account =
        IdentityAccount.restore(
            admin,
            new OidcIdentity(ISSUER, "synthetic-admin"),
            IdentityChannel.STAFF,
            AccountStatus.ACTIVE,
            IdentityAccount.INITIAL_VERSION,
            List.of(role));
    transaction.required(
        () -> {
          accounts.save(account, -1);
          return null;
        });
  }

  @Test
  void factsOfTheRealUseCasesSatisfyTheContract() throws SQLException {
    var target = linkActivated();
    assign(assignCommand(target, 2));
    setStatus(statusCommand(target, AccountStatus.SUSPENDED, 3));

    var rows =
        database.select(
            "SELECT concat_ws('~', event_type, id, aggregate_ref, aggregate_version,"
                + " payload::text) FROM outbox_event ORDER BY aggregate_version");

    assertThat(rows)
        .extracting(row -> row.split("~", 2)[0])
        .containsExactly("IdentityLinked", "RoleAssignmentChanged", "AccountSuspended");
    for (var row : rows) {
      var column = row.split("~", 5);
      var envelope =
          JsonMapper.builder()
              .build()
              .readValue(column[4], new TypeReference<Map<String, Object>>() {});
      assertThat(AsyncApiContract.violations(column[0], column[4])).as(column[0]).isEmpty();
      assertThat(envelope)
          .containsEntry("eventId", column[1])
          .containsEntry("eventType", column[0])
          .containsEntry("schemaVersion", 1)
          .containsEntry("producer", "identity-svc")
          .containsEntry("aggregateType", "identity")
          .containsEntry("aggregateRef", column[2])
          .containsEntry("aggregateVersion", column[3])
          .containsEntry("environment", "dev")
          .containsEntry("audience", "restricted")
          .containsEntry("occurredAt", NOW.toString())
          .doesNotContainKey("aggregateId");
      assertThat(envelope.get("payload"))
          .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
          .containsEntry("accountRef", target.toString());
      assertThat(column[4])
          .doesNotContain(ISSUER, SUBJECT, DIRECTORY_REF, PROOF_REF, admin.toString());
    }
  }

  @Test
  void rolledBackLinkLeavesNoOutboxRow() throws SQLException {
    assertRolledBack(() -> link(linkCommand()), 0);
    assertThat(database.count("SELECT count(*) FROM identity_account")).isEqualTo(1);
  }

  @Test
  void rolledBackRoleChangeLeavesNoOutboxRow() throws SQLException {
    var target = linkActivated();

    assertRolledBack(() -> assign(assignCommand(target, 2)), 1);
    assertThat(version(target)).isEqualTo(2);
  }

  @Test
  void rolledBackSuspensionLeavesNoOutboxRow() throws SQLException {
    var target = linkActivated();

    assertRolledBack(() -> setStatus(statusCommand(target, AccountStatus.SUSPENDED, 2)), 1);
    assertThat(version(target)).isEqualTo(2);
  }

  /** Links an account and activates it, which publishes no fact. */
  private UUID linkActivated() {
    var target = link(linkCommand()).accountRef();
    setStatus(statusCommand(target, AccountStatus.ACTIVE, 1));
    return target;
  }

  /** Fails the step that follows the outbox append: completing the command receipt. */
  private static void assertRolledBack(Runnable change, long eventsBefore) throws SQLException {
    database.executeAsAdmin(
        "CREATE FUNCTION synthetic_failure() RETURNS trigger LANGUAGE plpgsql "
            + "AS $$ BEGIN RAISE EXCEPTION 'synthetic failure'; END $$");
    database.executeAsAdmin(
        "CREATE TRIGGER synthetic_failure BEFORE UPDATE ON idempotency_record "
            + "FOR EACH ROW EXECUTE FUNCTION synthetic_failure()");
    try {
      assertThatThrownBy(change::run).hasStackTraceContaining("synthetic failure");
    } finally {
      database.executeAsAdmin("DROP FUNCTION synthetic_failure() CASCADE");
    }
    assertThat(database.count("SELECT count(*) FROM outbox_event")).isEqualTo(eventsBefore);
  }

  private static long version(UUID account) throws SQLException {
    return database.count("SELECT row_version FROM identity_account WHERE id = '" + account + "'");
  }

  private LinkInstitutionalUserCommand linkCommand() {
    return new LinkInstitutionalUserCommand(
        admin,
        ISSUER,
        SUBJECT,
        InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
        InstitutionalScope.parse("WORKS:w-1"),
        0,
        UUID.randomUUID());
  }

  private AssignInstitutionalRolesCommand assignCommand(UUID target, long version) {
    var role =
        new RoleScope(
            InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR,
            InstitutionalScope.parse("GEO:" + "a".repeat(116)),
            null,
            null);
    return new AssignInstitutionalRolesCommand(
        admin, target, List.of(role), version, UUID.randomUUID());
  }

  private SetInstitutionalUserStatusCommand statusCommand(
      UUID target, AccountStatus status, long version) {
    return new SetInstitutionalUserStatusCommand(
        admin, target, status, "POLICY_REVIEW", version, UUID.randomUUID());
  }

  private static InstitutionalUser link(LinkInstitutionalUserCommand command) {
    var transaction = new JdbcIdentityTransaction(database.runtimeDataSource());
    var proof = new StaffSubjectProof(DIRECTORY_REF, PROOF_REF, "SYNTHETIC", NOW.minusSeconds(60));
    return new LinkInstitutionalUserService(
            new JdbcIdentityAccountRepository(transaction),
            new JdbcIdentityPersonLinkRepository(transaction),
            identity -> Optional.of(proof),
            new JdbcCommandReceiptRepository(transaction),
            new JdbcIdentityEventOutbox(transaction),
            new JdbcIdentitySecurityEventLog(transaction),
            transaction,
            Clock.fixed(NOW, ZoneOffset.UTC),
            InstitutionalFakes.passThroughTelemetry())
        .link(command);
  }

  private static void assign(AssignInstitutionalRolesCommand command) {
    var transaction = new JdbcIdentityTransaction(database.runtimeDataSource());
    new AssignInstitutionalRolesService(
            new JdbcIdentityAccountRepository(transaction),
            new JdbcCommandReceiptRepository(transaction),
            new JdbcIdentityEventOutbox(transaction),
            new JdbcIdentitySecurityEventLog(transaction),
            transaction,
            Clock.fixed(NOW, ZoneOffset.UTC),
            InstitutionalFakes.passThroughTelemetry(),
            new InstitutionalFakes.Sessions())
        .assign(command);
  }

  private static void setStatus(SetInstitutionalUserStatusCommand command) {
    var transaction = new JdbcIdentityTransaction(database.runtimeDataSource());
    new SetInstitutionalUserStatusService(
            new JdbcIdentityAccountRepository(transaction),
            new JdbcCommandReceiptRepository(transaction),
            new JdbcIdentityEventOutbox(transaction),
            new JdbcIdentitySecurityEventLog(transaction),
            transaction,
            Clock.fixed(NOW, ZoneOffset.UTC),
            InstitutionalFakes.passThroughTelemetry(),
            new InstitutionalFakes.Sessions())
        .setStatus(command);
  }
}
