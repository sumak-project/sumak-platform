package ec.gob.sumak.works.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.DuplicateCupException;
import ec.gob.sumak.works.application.ManageWorkCommands;
import ec.gob.sumak.works.application.ManageWorkService;
import ec.gob.sumak.works.application.PublishWorkCommand;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.WorkSpec;
import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import ec.gob.sumak.works.domain.WorkProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** V3 columns, the tracking seed and the manage commands over real PostgreSQL. */
class WorkTrackingIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresWorkStore works;
  private static ManageWorkService manage;
  private static PublishWorkService publish;
  private static final Caller ADMIN =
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
    var outbox = new PostgresOutboxStore(jdbc);
    var unit =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    manage = new ManageWorkService(works, works, outbox, unit, Clock.systemUTC(), UUID::randomUUID);
    publish = new PublishWorkService(works, works, outbox, unit, Clock.systemUTC());
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static WorkSpec spec(String cup) {
    return new WorkSpec(
        "Obra IT",
        "Ruray",
        UUID.randomUUID(),
        new WorkProfile(
            cup,
            "Descripcion",
            null,
            null,
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            "Centro",
            null,
            "Vialidad",
            null,
            "ROADS",
            2026,
            LocalDate.parse("2026-05-25"),
            LocalDate.parse("2026-08-25"),
            new BigDecimal("22000.00"),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "Ing. Perez",
            0,
            false));
  }

  @Test
  void theSeedIsReadableWithItsTrackingContent() {
    var page = new PublishedWorksQueryService(works).page(null, 50, null);

    var sewer =
        page.items().stream()
            .filter(w -> w.profile() != null && w.profile().cup().equals("SYN-TRK-0005"))
            .findFirst()
            .orElseThrow();
    assertThat(sewer.profile().carryover()).isTrue();
    assertThat(sewer.profile().remainingAmount()).isEqualByComparingTo("500000.00");
    assertThat(sewer.profile().termMonths()).isEqualTo(14);
  }

  @Test
  void createUpdatePublishAndProgressPersistWithHistoryAndOutbox() {
    var spec = spec("IT-CUP-1");
    var command = UUID.randomUUID();
    var created = manage.create(new ManageWorkCommands.Create(command, spec), ADMIN);
    assertThat(manage.create(new ManageWorkCommands.Create(command, spec), ADMIN).workRef())
        .isEqualTo(created.workRef());
    assertThatThrownBy(
            () ->
                manage.create(
                    new ManageWorkCommands.Create(UUID.randomUUID(), spec("IT-CUP-1")), ADMIN))
        .isInstanceOf(DuplicateCupException.class);

    var published =
        publish.publish(
            new PublishWorkCommand(created.workRef(), created.version(), UUID.randomUUID(), null),
            ADMIN);
    var progress =
        manage.updateProgress(
            new ManageWorkCommands.Progress(
                UUID.randomUUID(),
                created.workRef(),
                published.version(),
                new BigDecimal("45.00"),
                new BigDecimal("60.00"),
                1),
            ADMIN);

    assertThat(progress.version()).isEqualTo(published.version() + 1);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM public_work WHERE id = ?", String.class, created.workRef()))
        .isEqualTo("IN_PROGRESS");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM outbox_event WHERE event_type = 'WorkChanged'"
                    + " AND aggregate_ref = ?",
                Integer.class,
                created.workRef()))
        .isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM work_status_history WHERE work_id = ?",
                Integer.class,
                created.workRef()))
        .isEqualTo(3);
  }
}
