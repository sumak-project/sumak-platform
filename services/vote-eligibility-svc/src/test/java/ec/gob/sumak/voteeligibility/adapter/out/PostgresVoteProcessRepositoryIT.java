package ec.gob.sumak.voteeligibility.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.voteeligibility.application.port.IdempotencyEntry;
import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** JDBC adapter, idempotency store and V1 constraints over real PostgreSQL (needs Docker). */
class PostgresVoteProcessRepositoryIT {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresVoteProcessRepository repository;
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
    repository = new PostgresVoteProcessRepository(jdbc);
    idempotency = new PostgresIdempotencyStore(jdbc);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static VoteProcess process(UUID... programs) {
    var options =
        java.util.Arrays.stream(programs)
            .map(p -> VoteOption.create(UUID.randomUUID(), p, UUID.randomUUID(), "Option", NOW))
            .toList();
    return VoteProcess.draft(
        UUID.randomUUID(),
        "Budget 2027",
        Instant.parse("2027-01-10T08:00:00Z"),
        Instant.parse("2027-01-12T20:00:00Z"),
        UUID.randomUUID(),
        "blind-v0",
        UUID.randomUUID(),
        options,
        NOW);
  }

  @Test
  void roundTripKeepsEveryColumnAndOption() {
    var original = process(UUID.randomUUID(), UUID.randomUUID());
    repository.add(original);
    var stored = repository.findById(original.id()).orElseThrow();
    assertThat(stored.title()).isEqualTo(original.title());
    assertThat(stored.opensAt()).isEqualTo(original.opensAt());
    assertThat(stored.closesAt()).isEqualTo(original.closesAt());
    assertThat(stored.status()).isEqualTo(VoteProcessStatus.DRAFT);
    assertThat(stored.ruleRef()).isEqualTo(original.ruleRef());
    assertThat(stored.territoryVersionRef()).isEqualTo(original.territoryVersionRef());
    assertThat(stored.rowVersion()).isEqualTo(1L);
    assertThat(stored.options()).hasSize(2);
    assertThat(stored.options()).allMatch(VoteOption::enabled);
  }

  @Test
  void unknownProcessIsEmpty() {
    assertThat(repository.findById(UUID.randomUUID())).isEmpty();
  }

  @Test
  void databaseRejectsInvertedDatesAndRepeatedPrograms() {
    var id = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO vote_process (id, title, opens_at, closes_at, rule_ref,"
                        + " protocol_version) VALUES (?, 't', now(), now() - interval '1 day', ?,"
                        + " 'p')",
                    id,
                    UUID.randomUUID()))
        .isInstanceOf(DataIntegrityViolationException.class);
    var program = UUID.randomUUID();
    var added = process(program);
    repository.add(added);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO vote_option (id, process_id, program_ref, display_label)"
                        + " VALUES (?, ?, ?, 'dup')",
                    UUID.randomUUID(),
                    added.id(),
                    program))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void addingTheSameProcessTwiceIsAStoreFailure() {
    var p = process(UUID.randomUUID());
    repository.add(p);
    assertThatThrownBy(() -> repository.add(p)).isInstanceOf(VoteStoreException.class);
  }

  @Test
  void idempotencyRegistersOnceAndFindsIt() {
    var entry =
        new IdempotencyEntry(
            "vote-process",
            "CreateVoteProcess",
            UUID.randomUUID(),
            "a".repeat(64),
            UUID.randomUUID());
    assertThat(idempotency.find(entry.scopeKey(), entry.operation(), entry.commandId())).isEmpty();
    assertThat(idempotency.register(entry)).isTrue();
    assertThat(idempotency.register(entry)).isFalse();
    assertThat(idempotency.find(entry.scopeKey(), entry.operation(), entry.commandId()))
        .contains(entry);
  }

  @Test
  void outboxAndInboxExistAndStartEmpty() {
    assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event", Long.class)).isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM inbox_event", Long.class)).isZero();
    assertThat(
            jdbc.queryForList(
                "SELECT 1 FROM information_schema.columns WHERE table_name = 'outbox_event'"
                    + " AND column_name = 'lease_until'"))
        .hasSize(1);
  }

  @Test
  void updateOpensTheProcessOnlyAtTheExpectedVersionAndKeepsTheHash() {
    var original = process(UUID.randomUUID());
    repository.add(original);
    var hash = "a".repeat(64);
    var opened = original.open(hash, NOW.plusSeconds(5));

    assertThat(repository.update(opened, 99L)).isFalse();
    assertThat(repository.update(opened, 1L)).isTrue();
    assertThat(repository.update(opened, 1L)).isFalse();

    var stored = repository.findById(original.id()).orElseThrow();
    assertThat(stored.status()).isEqualTo(VoteProcessStatus.OPEN);
    assertThat(stored.rowVersion()).isEqualTo(2L);
    assertThat(stored.snapshotHash()).contains(hash);
  }

  @Test
  void anOpenRowWithoutHashViolatesTheV2Constraint() {
    var original = process(UUID.randomUUID());
    repository.add(original);
    assertThatThrownBy(
            () ->
                jdbc.update("UPDATE vote_process SET status = 'OPEN' WHERE id = ?", original.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE vote_process SET snapshot_hash = 'XYZ' WHERE id = ?", original.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void theOutboxRowCommitsWithTheEventAndIgnoresADuplicateVersion() {
    var outbox = new PostgresOutboxStore(jdbc);
    var id = UUID.randomUUID();
    var event =
        new ec.gob.sumak.voteeligibility.application.port.VoteEvent(
            UUID.randomUUID(),
            "VoteProcess",
            id,
            2L,
            "VoteProcessPrepared",
            1,
            "{\"processRef\":\"" + id + "\"}",
            NOW);
    outbox.add(event);
    var count =
        jdbc.queryForObject(
            "SELECT count(*) FROM outbox_event WHERE aggregate_ref = ? AND state = 'PENDING'",
            Integer.class,
            id);
    assertThat(count).isEqualTo(1);
    var duplicate =
        new ec.gob.sumak.voteeligibility.application.port.VoteEvent(
            UUID.randomUUID(), "VoteProcess", id, 2L, "VoteProcessPrepared", 1, "{}", NOW);
    assertThatThrownBy(() -> outbox.add(duplicate)).isInstanceOf(IllegalStateException.class);
    // The container is shared: leave the outbox empty for outboxAndInboxExistAndStartEmpty.
    jdbc.update("DELETE FROM outbox_event WHERE aggregate_ref = ?", id);
  }
}
