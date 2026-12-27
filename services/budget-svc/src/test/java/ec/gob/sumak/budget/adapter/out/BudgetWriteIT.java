package ec.gob.sumak.budget.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.application.AddBudgetLineService;
import ec.gob.sumak.budget.application.AddBudgetProgramService;
import ec.gob.sumak.budget.application.AddFundingSourceService;
import ec.gob.sumak.budget.application.CloseFiscalYearService;
import ec.gob.sumak.budget.application.CreateBudgetVersionService;
import ec.gob.sumak.budget.application.CreateFiscalYearService;
import ec.gob.sumak.budget.application.PublishBudgetVersionService;
import ec.gob.sumak.budget.application.PublishedBudgetsQueryService;
import ec.gob.sumak.budget.application.StaleVersionException;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.InstitutionalRole;
import ec.gob.sumak.budget.application.port.RoleGrant;
import ec.gob.sumak.budget.domain.BudgetAmounts;
import ec.gob.sumak.budget.domain.FiscalYearClosedException;
import ec.gob.sumak.budget.domain.FundingKind;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** The write model over real PostgreSQL, using the runtime role and the opt-in synthetic seed. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BudgetWriteIT {
  private static final UUID CLASSIFIER = UUID.fromString("e2000000-0000-4000-8000-000000000003");
  private static final Caller WRITER =
      new Caller(
          UUID.randomUUID(),
          List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL")));

  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresBudgetStore store;
  private static PostgresOutboxStore outbox;
  private static CreateFiscalYearService createYear;
  private static CreateBudgetVersionService createVersion;
  private static AddFundingSourceService addSource;
  private static AddBudgetProgramService addProgram;
  private static AddBudgetLineService addLine;
  private static PublishBudgetVersionService publish;
  private static CloseFiscalYearService close;
  private static UUID year;
  private static UUID version;
  private static UUID program;
  private static UUID source;

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    BudgetDatabase.prepare(postgres);
    var dataSource = BudgetDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    store = new PostgresBudgetStore(jdbc);
    outbox = new PostgresOutboxStore(jdbc);
    var unit =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    createYear = new CreateFiscalYearService(store, store, unit);
    createVersion = new CreateBudgetVersionService(store, store, store, unit);
    addSource = new AddFundingSourceService(store, store, store, unit);
    addProgram = new AddBudgetProgramService(store, store, store, unit);
    addLine = new AddBudgetLineService(store, store, store, store, store, store, store, unit);
    publish = new PublishBudgetVersionService(store, store, store, outbox, unit, Clock.systemUTC());
    close = new CloseFiscalYearService(store, store, unit);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static int count(String table) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
  }

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  @Test
  @Order(1)
  void aBudgetIsBuiltPublishedWithItsEventAndReplaysOnce() {
    var yearCommand = new CreateFiscalYearService.Command(2026, UUID.randomUUID());
    year = createYear.execute(yearCommand, WRITER).resourceRef();
    assertThat(createYear.execute(yearCommand, WRITER).resourceRef()).isEqualTo(year);
    version =
        createVersion
            .execute(new CreateBudgetVersionService.Command(year, UUID.randomUUID()), WRITER)
            .resourceRef();
    source =
        addSource
            .execute(
                new AddFundingSourceService.Command(
                    year, "TAX-1", "Synthetic tax", FundingKind.TAX, d("1000"), UUID.randomUUID()),
                WRITER)
            .resourceRef();
    program =
        addProgram
            .execute(
                new AddBudgetProgramService.Command(
                    year, "P-1", "Roads", "Synthetic", null, UUID.randomUUID()),
                WRITER)
            .resourceRef();
    addLine.execute(
        new AddBudgetLineService.Command(
            version,
            program,
            CLASSIFIER,
            source,
            new BudgetAmounts(d("100"), d("100.50"), d("80"), d("60"), d("10")),
            UUID.randomUUID()),
        WRITER);
    var publication = new PublishBudgetVersionService.Command(version, 1, UUID.randomUUID());

    var first = publish.execute(publication, WRITER);
    var replay = publish.execute(publication, WRITER);

    assertThat(replay).isEqualTo(first);
    assertThat(first.sequence()).isEqualTo(1);
    assertThat(count("outbox_event")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(6);
    assertThat(
            jdbc.queryForObject(
                "SELECT approved_by_ref FROM budget_version WHERE id = ?", UUID.class, version))
        .isEqualTo(WRITER.accountRef());
    assertThat(new PublishedBudgetsQueryService(store).page(2026, 10, null).items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.totalCodified()).isEqualByComparingTo("100.50");
              assertThat(item.lineCount()).isEqualTo(1);
            });
  }

  @Test
  @Order(2)
  void theDatabaseRefusesALineThatBreaksTheInvariant() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    INSERT INTO budget_line (id, budget_version_id, program_id, classifier_item_id,
                      funding_source_id, codified_amount, committed_amount, accrued_amount)
                    VALUES (?, ?, ?, ?, ?, 10, 5, 6)
                    """,
                    UUID.randomUUID(),
                    version,
                    program,
                    UUID.fromString("e2000000-0000-4000-8000-000000000002"),
                    source))
        .hasMessageContaining("ck_budget_line_invariant");
  }

  @Test
  @Order(3)
  void concurrentPublicationsOfOneVersionPublishItOnce() throws Exception {
    var next =
        createVersion
            .execute(new CreateBudgetVersionService.Command(year, UUID.randomUUID()), WRITER)
            .resourceRef();
    Callable<Boolean> attempt =
        () -> {
          try {
            publish.execute(
                new PublishBudgetVersionService.Command(next, 1, UUID.randomUUID()), WRITER);
            return true;
          } catch (StaleVersionException stale) {
            return false;
          }
        };
    var executor = Executors.newFixedThreadPool(2);
    try {
      var outcomes = executor.invokeAll(List.of(attempt, attempt));

      assertThat(List.of(outcomes.get(0).get(), outcomes.get(1).get()))
          .containsExactlyInAnyOrder(true, false);
    } finally {
      executor.shutdownNow();
    }
    assertThat(count("outbox_event")).isEqualTo(2);
  }

  @Test
  @Order(4)
  void relayLeasesEachPendingEventOnceUntilPublished() {
    var now = Instant.now();

    var leased = outbox.lease(10, now, now.plusSeconds(60));

    assertThat(leased).hasSize(2);
    assertThat(outbox.lease(10, now, now.plusSeconds(60))).isEmpty();
    outbox.markPublished(leased.get(0), now);
    outbox.reschedule(leased.get(1), now.plusSeconds(1));
    var later = now.plusSeconds(120);
    assertThat(outbox.lease(10, later, later.plusSeconds(60))).hasSize(1);
  }

  @Test
  @Order(5)
  void aClosedYearRefusesWritesAndTheRuntimeRoleCannotChangeTheSchema() {
    close.execute(new CloseFiscalYearService.Command(year, 1, UUID.randomUUID()), WRITER);

    assertThatThrownBy(
            () ->
                createVersion.execute(
                    new CreateBudgetVersionService.Command(year, UUID.randomUUID()), WRITER))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(() -> jdbc.execute("DROP TABLE budget_line"))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
  }
}
