package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.PublishWorkCommand;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.StaleWorkVersionException;
import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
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

/** Publication over real PostgreSQL, using the runtime role; each test takes its own seed work. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WorksPublicationIT {
  // The tracking seed also publishes works; the draft seed works 1 and 2 live in this parish.
  private static final UUID DRAFT_PARISH =
      UUID.fromString("d1000000-0000-4000-8000-000000000001");
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresWorkStore works;
  private static PostgresOutboxStore outbox;
  private static PublishWorkService service;

  private static final Caller PUBLISHER =
      new Caller(
          UUID.randomUUID(),
          List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL")));

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    WorksDatabase.prepare(postgres);
    var dataSource = WorksDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    works = new PostgresWorkStore(jdbc);
    outbox = new PostgresOutboxStore(jdbc);
    service =
        new PublishWorkService(
            works,
            works,
            outbox,
            new TransactionalUnitOfWork(
                new TransactionTemplate(new DataSourceTransactionManager(dataSource))),
            Clock.systemUTC());
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static UUID seed(int number) {
    return UUID.fromString("a1000000-0000-4000-8000-00000000000" + number);
  }

  private static int count(String table) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
  }

  @Test
  @Order(1)
  void publicationCommitsStateHistoryCommandAndEventAndReplaysOnce() {
    var command = new PublishWorkCommand(seed(1), 1, UUID.randomUUID(), UUID.randomUUID());

    var first = service.publish(command, PUBLISHER);
    var replay = service.publish(command, PUBLISHER);

    assertThat(replay).isEqualTo(first);
    assertThat(count("work_status_history")).isEqualTo(1);
    assertThat(count("idempotency_record")).isEqualTo(1);
    assertThat(count("outbox_event")).isEqualTo(1);
    assertThat(new PublishedWorksQueryService(works).page(DRAFT_PARISH, 10, null).items())
        .singleElement()
        .satisfies(work -> assertThat(work.incidentRef()).isEqualTo(command.incidentRef()));
  }

  @Test
  @Order(2)
  void concurrentCommandsOnOneWorkPublishItOnce() throws Exception {
    Callable<Boolean> attempt =
        () -> {
          try {
            service.publish(new PublishWorkCommand(seed(2), 1, UUID.randomUUID(), null), PUBLISHER);
            return true;
          } catch (StaleWorkVersionException stale) {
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
  @Order(3)
  void keysetPagingAndParishFilterRunInSql() {
    var query = new PublishedWorksQueryService(works);

    var first = query.page(DRAFT_PARISH, 1, null);
    var second = query.page(DRAFT_PARISH, 1, first.nextCursor());

    assertThat(first.items().get(0).id()).isEqualTo(seed(2));
    assertThat(second.items().get(0).id()).isEqualTo(seed(1));
    assertThat(second.nextCursor()).isEmpty();
    assertThat(query.page(UUID.randomUUID(), 10, null).items()).isEmpty();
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
  void theRuntimeRoleCannotChangeTheSchema() {
    assertThatThrownBy(() -> jdbc.execute("DROP TABLE public_work"))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
  }
}
