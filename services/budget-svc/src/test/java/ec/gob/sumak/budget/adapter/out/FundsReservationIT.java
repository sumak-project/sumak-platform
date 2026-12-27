package ec.gob.sumak.budget.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.budget.application.ReserveFundsService;
import ec.gob.sumak.budget.application.ReserveFundsService.Outcome;
import ec.gob.sumak.budget.domain.FundsRequest;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** The funds reservation transaction over real PostgreSQL with the runtime role. */
class FundsReservationIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static ReserveFundsService service;
  private static UUID line;
  private static final AtomicInteger NEXT_YEAR = new AtomicInteger(2031);

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    BudgetDatabase.prepare(postgres);
    var dataSource = BudgetDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    var funds = new PostgresFundsStore(jdbc);
    service =
        new ReserveFundsService(
            new PostgresFundsInbox(jdbc),
            funds,
            funds,
            new PostgresFundsOutbox(jdbc),
            new TransactionalUnitOfWork(
                new TransactionTemplate(new DataSourceTransactionManager(dataSource))),
            Clock.systemUTC(),
            UUID::randomUUID);
    line = publishedLine("100.00");
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  /** Inserts a published version with one line directly: the write model is tested elsewhere. */
  private static UUID publishedLine(String codified) {
    var year = UUID.randomUUID();
    var version = UUID.randomUUID();
    var program = UUID.randomUUID();
    var source = UUID.randomUUID();
    var id = UUID.randomUUID();
    var classifier = UUID.fromString("e2000000-0000-4000-8000-000000000003");
    int yearNumber = NEXT_YEAR.getAndIncrement();
    jdbc.update(
        "INSERT INTO fiscal_year (id, year, starts_on, ends_on) VALUES (?, ?,"
            + " make_date(?, 1, 1), make_date(?, 12, 31))",
        year,
        yearNumber,
        yearNumber,
        yearNumber);
    jdbc.update(
        "INSERT INTO budget_version (id, fiscal_year_id, version, status, published_at)"
            + " VALUES (?, ?, 1, 'PUBLISHED', now())",
        version,
        year);
    jdbc.update(
        "INSERT INTO budget_program (id, fiscal_year_id, code, name, description)"
            + " VALUES (?, ?, 'P', 'Synthetic', 'Synthetic')",
        program,
        year);
    jdbc.update(
        "INSERT INTO funding_source (id, fiscal_year_id, code, name, kind) VALUES (?, ?, 'S',"
            + " 'Synthetic', 'TAX')",
        source,
        year);
    jdbc.update(
        "INSERT INTO budget_line (id, budget_version_id, program_id, classifier_item_id,"
            + " funding_source_id, codified_amount) VALUES (?, ?, ?, ?, ?, ?::numeric)",
        id,
        version,
        program,
        classifier,
        source,
        codified);
    return id;
  }

  private static ReserveFundsService.Command command(UUID requestRef, UUID lineRef, String amount) {
    return new ReserveFundsService.Command(
        UUID.randomUUID(),
        "digest",
        new FundsRequest(
            requestRef, "PAYMENT_VOUCHER", UUID.randomUUID(), lineRef, new BigDecimal(amount)));
  }

  private static BigDecimal committed(UUID lineRef) {
    return jdbc.queryForObject(
        "SELECT committed_amount FROM budget_line WHERE id = ?", BigDecimal.class, lineRef);
  }

  private static int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  @Test
  void reservesOnceAndReplaysWithoutASecondCommitmentOrEvent() {
    var request = UUID.randomUUID();
    var first = command(request, line, "30.00");

    assertThat(service.reserve(first)).isEqualTo(Outcome.RESERVED);
    assertThat(service.reserve(first)).isEqualTo(Outcome.DUPLICATE_EVENT);
    assertThat(service.reserve(command(request, line, "30.00"))).isEqualTo(Outcome.REPLAYED);

    assertThat(committed(line)).isEqualByComparingTo("30.00");
    assertThat(count("SELECT count(*) FROM funds_commitment WHERE request_ref = ?", request))
        .isEqualTo(1);
    assertThat(
            count(
                "SELECT count(*) FROM outbox_event WHERE aggregate_ref = ? AND event_type ="
                    + " 'FundsReserved'",
                request))
        .isEqualTo(1);
  }

  @Test
  void rejectsInsufficientFundsKeepsTheLineAndWritesFundsRejected() {
    var own = publishedLine("10.00");
    var request = UUID.randomUUID();

    assertThat(service.reserve(command(request, own, "10.01"))).isEqualTo(Outcome.REJECTED);

    assertThat(committed(own)).isEqualByComparingTo("0");
    assertThat(
            jdbc.queryForObject(
                "SELECT payload->>'reasonCode' FROM outbox_event WHERE aggregate_ref = ?",
                String.class,
                request))
        .isEqualTo("INSUFFICIENT_FUNDS");
  }

  @Test
  void anUnknownLineIsRejected() {
    assertThat(service.reserve(command(UUID.randomUUID(), UUID.randomUUID(), "1.00")))
        .isEqualTo(Outcome.REJECTED);
  }

  @Test
  void concurrentRequestsNeverCommitMoreThanTheApprovedAmount() throws Exception {
    var own = publishedLine("100.00");
    Callable<Outcome> attempt = () -> service.reserve(command(UUID.randomUUID(), own, "60.00"));
    var executor = Executors.newFixedThreadPool(4);
    try {
      var outcomes =
          executor.invokeAll(List.of(attempt, attempt, attempt, attempt)).stream()
              .map(
                  future -> {
                    try {
                      return future.get();
                    } catch (Exception failure) {
                      throw new IllegalStateException(failure);
                    }
                  })
              .toList();

      assertThat(outcomes.stream().filter(o -> o == Outcome.RESERVED)).hasSize(1);
      assertThat(outcomes.stream().filter(o -> o == Outcome.REJECTED)).hasSize(3);
    } finally {
      executor.shutdownNow();
    }
    assertThat(committed(own)).isEqualByComparingTo("60.00");
  }
}
