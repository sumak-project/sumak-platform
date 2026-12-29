package ec.gob.sumak.votetally.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.votetally.application.port.IdempotencyEntry;
import ec.gob.sumak.votetally.domain.TallyRun;
import ec.gob.sumak.votetally.domain.TallyStatus;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** Repository, idempotency store and V1 constraints over real PostgreSQL (needs Docker). */
class PostgresTallyRunRepositoryIT {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresTallyRunRepository runs;
  private static PostgresIdempotencyStore idempotency;

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
    jdbc = new JdbcTemplate(ds);
    runs = new PostgresTallyRunRepository(jdbc);
    idempotency = new PostgresIdempotencyStore(jdbc);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static TallyRun run(UUID process, String hash) {
    return TallyRun.register(UUID.randomUUID(), process, 1, hash, "scoring-3-2-1.v1", NOW);
  }

  @Test
  void roundTripKeepsEveryColumn() {
    var run = run(UUID.randomUUID(), "c".repeat(64));
    assertThat(runs.add(run)).isTrue();
    var stored = runs.findById(run.id()).orElseThrow();
    assertThat(stored.status()).isEqualTo(TallyStatus.PENDING);
    assertThat(stored.processRef()).isEqualTo(run.processRef());
    assertThat(stored.inputSetHash()).isEqualTo(run.inputSetHash());
    assertThat(stored.algorithmVersion()).isEqualTo("scoring-3-2-1.v1");
    assertThat(stored.ballotCount()).isZero();
    assertThat(stored.rowVersion()).isEqualTo(1);
    assertThat(runs.findByNaturalKey(run.processRef(), 1, "scoring-3-2-1.v1"))
        .map(TallyRun::id)
        .contains(run.id());
  }

  @Test
  void secondRunForTheSameNaturalKeyIsNotAdded() {
    var process = UUID.randomUUID();
    assertThat(runs.add(run(process, "d".repeat(64)))).isTrue();
    assertThat(runs.add(run(process, "d".repeat(64)))).isFalse();
  }

  @Test
  void concurrentRegistrationOfTheSameKeyStoresOneRun() throws Exception {
    var process = UUID.randomUUID();
    var pool = Executors.newFixedThreadPool(8);
    try {
      var results =
          pool.invokeAll(
              IntStream.range(0, 16)
                  .<Callable<Boolean>>mapToObj(i -> () -> runs.add(run(process, "e".repeat(64))))
                  .toList());
      long added = 0;
      for (var result : results) {
        if (result.get()) {
          added++;
        }
      }
      assertThat(added).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void idempotencyRegisterIsOnceAndFindReturnsTheEntry() {
    var command = UUID.randomUUID();
    var entry =
        new IdempotencyEntry(
            "vote-tally-run", "RegisterTallyRun", command, "f".repeat(64), UUID.randomUUID());
    assertThat(idempotency.register(entry)).isTrue();
    assertThat(idempotency.register(entry)).isFalse();
    assertThat(idempotency.find("vote-tally-run", "RegisterTallyRun", command)).contains(entry);
    assertThat(idempotency.find("vote-tally-run", "RegisterTallyRun", UUID.randomUUID())).isEmpty();
  }

  @Test
  void resultsViewChecksEnforcePointBounds() {
    var run = run(UUID.randomUUID(), "1".repeat(64));
    runs.add(run);
    var insert =
        """
        INSERT INTO vote_results_view (id, tally_run_id, option_ref, votes, weighted_points)
        VALUES (?, ?, ?, ?, ?)
        """;
    assertThat(jdbc.update(insert, UUID.randomUUID(), run.id(), UUID.randomUUID(), 2, 6)).isOne();
    assertThatThrownBy(
            () -> jdbc.update(insert, UUID.randomUUID(), run.id(), UUID.randomUUID(), 2, 1))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () -> jdbc.update(insert, UUID.randomUUID(), run.id(), UUID.randomUUID(), 2, 7))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void runStatusAndBallotCountChecksAreEnforced() {
    var run = run(UUID.randomUUID(), "2".repeat(64));
    runs.add(run);
    assertThatThrownBy(
            () -> jdbc.update("UPDATE vote_tally_run SET status = 'DONE' WHERE id = ?", run.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () -> jdbc.update("UPDATE vote_tally_run SET ballot_count = -1 WHERE id = ?", run.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
