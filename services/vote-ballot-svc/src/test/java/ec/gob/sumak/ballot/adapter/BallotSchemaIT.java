package ec.gob.sumak.ballot.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.ballot.adapter.out.PostgresIdempotencyStore;
import ec.gob.sumak.ballot.adapter.out.PostgresSnapshotRepository;
import ec.gob.sumak.ballot.application.port.IdempotencyEntry;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** V1 constraints and the JDBC adapters over real PostgreSQL (needs Docker; synthetic values). */
class BallotSchemaIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
    jdbc = new JdbcTemplate(ds);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static BallotProcessSnapshot snapshot(UUID process, String hash) {
    return BallotProcessSnapshot.install(
        process,
        "rule-1",
        "proto-1",
        new byte[] {1},
        hash,
        new byte[] {2},
        Instant.parse("2027-02-01T12:00:00Z"),
        Instant.parse("2027-02-01T20:00:00Z"),
        List.of(
            new BallotOptionSnapshot(UUID.randomUUID(), null),
            new BallotOptionSnapshot(UUID.randomUUID(), UUID.randomUUID())));
  }

  @Test
  void adapterStoresAndReadsASnapshotWithItsOptions() {
    var repository = new PostgresSnapshotRepository(jdbc);
    var process = UUID.randomUUID();
    var original = snapshot(process, "a".repeat(64));
    assertThat(repository.addIfAbsent(original)).isTrue();
    var stored = repository.find(process).orElseThrow();
    assertThat(stored.snapshotHash()).isEqualTo("a".repeat(64));
    assertThat(stored.options()).hasSize(2);
    assertThat(stored.opensAt()).isEqualTo(original.opensAt());
  }

  @Test
  void secondInstallOfTheSameProcessAddsNothing() {
    var repository = new PostgresSnapshotRepository(jdbc);
    var process = UUID.randomUUID();
    assertThat(repository.addIfAbsent(snapshot(process, "a".repeat(64)))).isTrue();
    assertThat(repository.addIfAbsent(snapshot(process, "b".repeat(64)))).isFalse();
    assertThat(repository.find(process).orElseThrow().snapshotHash()).isEqualTo("a".repeat(64));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM ballot_option_snapshot WHERE process_id = ?",
                Integer.class,
                process))
        .isEqualTo(2);
  }

  @Test
  void databaseRejectsAWindowThatDoesNotCloseAfterItOpens() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO ballot_process_snapshot (process_id, rule_version,"
                        + " protocol_version, public_key, snapshot_hash, signature, opens_at,"
                        + " closes_at) VALUES (?, 'r', 'p', ?, ?, ?, now(), now())",
                    UUID.randomUUID(),
                    new byte[] {1},
                    "a".repeat(64),
                    new byte[] {2}))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void databaseRejectsAnUnknownStateAndInconsistentSealing() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO ballot_process_snapshot (process_id, rule_version,"
                        + " protocol_version, public_key, snapshot_hash, signature, opens_at,"
                        + " closes_at, state) VALUES (?, 'r', 'p', ?, ?, ?, now(), now() + interval"
                        + " '1 hour', 'DONE')",
                    UUID.randomUUID(),
                    new byte[] {1},
                    "a".repeat(64),
                    new byte[] {2}))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO ballot_process_snapshot (process_id, rule_version,"
                        + " protocol_version, public_key, snapshot_hash, signature, opens_at,"
                        + " closes_at, state, sealed_version) VALUES (?, 'r', 'p', ?, ?, ?, now(),"
                        + " now() + interval '1 hour', 'READY', 1)",
                    UUID.randomUUID(),
                    new byte[] {1},
                    "a".repeat(64),
                    new byte[] {2}))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void optionRefIsUniquePerProcessAndNeedsItsProcess() {
    var process = UUID.randomUUID();
    new PostgresSnapshotRepository(jdbc).addIfAbsent(snapshot(process, "c".repeat(64)));
    var ref =
        jdbc.queryForObject(
            "SELECT option_ref FROM ballot_option_snapshot WHERE process_id = ? LIMIT 1",
            UUID.class,
            process);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO ballot_option_snapshot (process_id, option_ref) VALUES (?, ?)",
                    process,
                    ref))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO ballot_option_snapshot (process_id, option_ref) VALUES (?, ?)",
                    UUID.randomUUID(),
                    UUID.randomUUID()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void idempotencyEntryIsRegisteredOnce() {
    var store = new PostgresIdempotencyStore(jdbc);
    var entry =
        new IdempotencyEntry(
            "ballot",
            "InstallBallotSnapshot",
            UUID.randomUUID(),
            "d".repeat(64),
            UUID.randomUUID());
    assertThat(store.register(entry)).isTrue();
    assertThat(store.register(entry)).isFalse();
    assertThat(store.find("ballot", "InstallBallotSnapshot", entry.commandId())).contains(entry);
  }

  @Test
  void outboxAndInboxTablesExistWithTheStandardColumns() {
    assertThat(
            jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name ="
                    + " 'outbox_event'",
                String.class))
        .contains("event_id", "aggregate_ref", "state", "lease_until", "published_at");
    assertThat(
            jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name ="
                    + " 'inbox_event'",
                String.class))
        .contains("producer", "event_id", "payload_digest", "status");
  }

  @Test
  void snapshotTablesCarryNoIdentityOrTimingColumns() {
    var columns =
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name IN"
                + " ('ballot_process_snapshot','ballot_option_snapshot')",
            String.class);
    assertThat(columns)
        .noneMatch(
            c ->
                c.contains("created")
                    || c.contains("actor")
                    || c.contains("citizen")
                    || c.equals("ip")
                    || c.contains("subject"));
  }
}
