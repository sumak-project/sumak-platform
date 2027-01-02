package ec.gob.sumak.voteeligibility.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.voteeligibility.domain.DurationUnit;
import ec.gob.sumak.voteeligibility.domain.OptionPresentation;
import ec.gob.sumak.voteeligibility.domain.ProcessText;
import ec.gob.sumak.voteeligibility.domain.ProgramTint;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import ec.gob.sumak.voteeligibility.domain.VoteProject;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** V3 content columns, the project table and the opt-in synthetic seed (needs Docker). */
class VoteContentIT {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresVoteProcessRepository repository;
  private static PostgresVoteProcessCatalog catalog;

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    // Migrations plus the seed location, as the opt-in local run does.
    Flyway.configure()
        .dataSource(ds)
        .locations("classpath:db/migration", "classpath:db/seed")
        .load()
        .migrate();
    jdbc = new JdbcTemplate(ds);
    repository = new PostgresVoteProcessRepository(jdbc);
    catalog = new PostgresVoteProcessCatalog(jdbc);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @Test
  void theSeedGivesTheMobileContent() {
    var open = catalog.list(Optional.of(VoteProcessStatus.OPEN));
    assertThat(open).hasSize(1);
    var process = open.get(0);
    assertThat(process.title()).isEqualTo("Presupuesto Participativo 2027");
    assertThat(process.text().descriptionEs()).contains("infraestructura");
    assertThat(process.options()).hasSize(6);
    assertThat(process.options().get(0).presentation().tint()).isEqualTo(ProgramTint.BLUE);
    assertThat(process.options().get(0).presentation().audioSeconds()).isEqualTo(105);
    assertThat(process.options().stream().mapToInt(o -> o.projects().size()).sum()).isEqualTo(15);
    assertThat(process.options().get(0).projects().get(1).durationValue())
        .isEqualByComparingTo("1.5");
    assertThat(catalog.list(Optional.of(VoteProcessStatus.CLOSED))).hasSize(2);
  }

  @Test
  void aProcessWithContentRoundTripsAndProjectsAreReplaced() {
    var project =
        new VoteProject(
            UUID.randomUUID(),
            "Bacheo",
            "Ñan",
            new BigDecimal("3"),
            DurationUnit.WEEKS,
            new BigDecimal("40000"));
    var option =
        VoteOption.create(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            "Vialidad",
            1,
            new OptionPresentation("Ñankuna", "desc", null, "car", ProgramTint.BLUE, 105),
            List.of(project),
            NOW);
    var process =
        VoteProcess.draft(
            UUID.randomUUID(),
            "Budget 2028",
            Instant.parse("2028-01-10T08:00:00Z"),
            Instant.parse("2028-01-12T20:00:00Z"),
            UUID.randomUUID(),
            "blind-v0",
            null,
            List.of(option),
            new ProcessText("2028 Kullki", "Descripción", null),
            NOW);
    repository.add(process);

    var stored = repository.findById(process.id()).orElseThrow();
    assertThat(stored.text().titleKi()).isEqualTo("2028 Kullki");
    var storedOption = stored.options().get(0);
    assertThat(storedOption.presentation().icon()).isEqualTo("car");
    assertThat(storedOption.projects()).hasSize(1);
    assertThat(storedOption.projects().get(0).costUsd().toPlainString()).isEqualTo("40000.00");

    var revised =
        process.withOptionReplaced(
            storedOption.revised(
                null, "Vialidad", true, 1, OptionPresentation.NONE, List.of(), NOW.plusSeconds(1)),
            NOW.plusSeconds(1));
    assertThat(repository.update(revised, 1L)).isTrue();
    assertThat(repository.findById(process.id()).orElseThrow().options().get(0).projects())
        .isEmpty();
    assertThat(repository.update(revised, 1L)).isFalse();
  }

  @Test
  void theDatabaseRejectsABadTintAndANegativeCost() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE vote_option SET tint = 'RED' WHERE id ="
                        + " 'd2000000-0000-4000-8000-000000000001'"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE vote_option_project SET cost_usd = -1 WHERE id ="
                        + " 'e2000000-0000-4000-8000-000100000001'"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
