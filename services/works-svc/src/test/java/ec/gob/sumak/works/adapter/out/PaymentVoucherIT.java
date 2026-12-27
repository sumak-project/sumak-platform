package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.ApplyFundsOutcomeService;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Command;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Kind;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Outcome;
import ec.gob.sumak.works.application.IdempotencyConflictException;
import ec.gob.sumak.works.application.PublishWorkCommand;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.RegisterPaymentVoucherCommand;
import ec.gob.sumak.works.application.RegisterPaymentVoucherService;
import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import ec.gob.sumak.works.domain.VoucherState;
import ec.gob.sumak.works.domain.WorkNotPublishedException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The funds saga of works-svc over real PostgreSQL with the runtime role (NOT_RUN without Docker).
 */
class PaymentVoucherIT {
  private static final Caller ADMIN =
      new Caller(
          UUID.randomUUID(),
          List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL")));

  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static RegisterPaymentVoucherService register;
  private static ApplyFundsOutcomeService apply;
  private static UUID published;
  private static UUID draft;

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    WorksDatabase.prepare(postgres);
    var dataSource = WorksDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    var unit =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    var works = new PostgresWorkStore(jdbc);
    var vouchers = new PostgresPaymentVouchers(jdbc);
    register =
        new RegisterPaymentVoucherService(
            works,
            vouchers,
            new PostgresVoucherOutbox(jdbc),
            unit,
            Clock.systemUTC(),
            UUID::randomUUID);
    apply = new ApplyFundsOutcomeService(vouchers, new PostgresVoucherInbox(jdbc), unit);
    published = UUID.fromString("a1000000-0000-4000-8000-000000000001");
    draft = UUID.fromString("a1000000-0000-4000-8000-000000000002");
    new PublishWorkService(works, works, new PostgresOutboxStore(jdbc), unit, Clock.systemUTC())
        .publish(new PublishWorkCommand(published, 1, UUID.randomUUID(), null), ADMIN);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static RegisterPaymentVoucherCommand command(UUID work) {
    return new RegisterPaymentVoucherCommand(
        UUID.randomUUID(), work, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("75.25"));
  }

  private static int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  private static Command reserved(RegisterPaymentVoucherCommand c, UUID event, String digest) {
    return new Command(
        event,
        digest,
        Kind.RESERVED,
        c.requestRef(),
        c.certificateRef(),
        UUID.randomUUID(),
        c.claimedAmount(),
        null);
  }

  @Test
  void registrationCommitsVoucherAndEventOnceAndReplays() {
    var command = command(published);

    var first = register.register(command, ADMIN);
    var replay = register.register(command, ADMIN);

    assertThat(replay).isEqualTo(first);
    assertThat(first.state()).isEqualTo(VoucherState.PENDING_FUNDS);
    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE event_type = 'PaymentVoucherRegistered'"
                    + " AND aggregate_ref = ?",
                command.certificateRef()))
        .isEqualTo(1);
    assertThatThrownBy(
            () ->
                register.register(
                    new RegisterPaymentVoucherCommand(
                        command.certificateRef(),
                        published,
                        command.lineRef(),
                        UUID.randomUUID(),
                        command.claimedAmount()),
                    ADMIN))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void aDraftWorkIsRefusedAndLeavesNoRows() {
    var command = command(draft);

    assertThatThrownBy(() -> register.register(command, ADMIN))
        .isInstanceOf(WorkNotPublishedException.class);
    assertThat(
            count(
                "SELECT count(*) FROM payment_voucher WHERE request_ref = ?", command.requestRef()))
        .isZero();
  }

  @Test
  void theAnswerUpdatesTheVoucherOnceAndAReplayHasNoSecondEffect() {
    var command = command(published);
    register.register(command, ADMIN);
    var event = UUID.randomUUID();

    assertThat(apply.apply(reserved(command, event, "d1"))).isEqualTo(Outcome.APPLIED);
    assertThat(apply.apply(reserved(command, event, "d1"))).isEqualTo(Outcome.DUPLICATE_EVENT);
    assertThat(apply.apply(reserved(command, event, "other"))).isEqualTo(Outcome.EVENT_CONFLICT);
    assertThat(apply.apply(reserved(command, UUID.randomUUID(), "d2"))).isEqualTo(Outcome.STALE);

    assertThat(
            jdbc.queryForObject(
                "SELECT state || ':' || row_version FROM payment_voucher WHERE request_ref = ?",
                String.class,
                command.requestRef()))
        .isEqualTo("FUNDS_RESERVED:2");
  }

  @Test
  void concurrentAnswersDecideTheVoucherOnce() throws Exception {
    var command = command(published);
    register.register(command, ADMIN);
    Callable<Outcome> attempt = () -> apply.apply(reserved(command, UUID.randomUUID(), "d"));
    var executor = Executors.newFixedThreadPool(2);
    try {
      var outcomes = executor.invokeAll(List.of(attempt, attempt));

      assertThat(List.of(outcomes.get(0).get(), outcomes.get(1).get()))
          .containsExactlyInAnyOrder(Outcome.APPLIED, Outcome.STALE);
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void anUnknownRequestIsReportedWithoutAnInboxRow() {
    var before = count("SELECT count(*) FROM inbox_event");

    var outcome =
        apply.apply(
            new Command(
                UUID.randomUUID(),
                "d",
                Kind.REJECTED,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                null,
                "LINE_NOT_FOUND"));

    assertThat(outcome).isEqualTo(Outcome.UNKNOWN_REQUEST);
    assertThat(count("SELECT count(*) FROM inbox_event")).isEqualTo(before);
  }
}
