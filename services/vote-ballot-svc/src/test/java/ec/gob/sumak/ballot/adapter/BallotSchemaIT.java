package ec.gob.sumak.ballot.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.ballot.adapter.out.PostgresBallotSetReader;
import ec.gob.sumak.ballot.adapter.out.PostgresIdempotencyStore;
import ec.gob.sumak.ballot.adapter.out.PostgresOutboxStore;
import ec.gob.sumak.ballot.adapter.out.PostgresSealRepository;
import ec.gob.sumak.ballot.adapter.out.PostgresSnapshotRepository;
import ec.gob.sumak.ballot.adapter.out.TransactionalUnitOfWork;
import ec.gob.sumak.ballot.application.SealBallotSetCommand;
import ec.gob.sumak.ballot.application.SealBallotSetService;
import ec.gob.sumak.ballot.application.port.IdempotencyEntry;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import ec.gob.sumak.ballot.domain.SnapshotState;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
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

  private static void insertBallot(UUID process) {
    jdbc.update(
        "INSERT INTO anonymous_ballot (id, process_id, ballot_digest) VALUES (?, ?, ?)",
        UUID.randomUUID(),
        process,
        new byte[] {1, 2, 3});
  }

  @Test
  void sealPersistsTheSnapshotStateTheSealRowAndTheOutboxEventAtomically() {
    var snapshots = new PostgresSnapshotRepository(jdbc);
    var process = UUID.randomUUID();
    var original = snapshot(process, "e".repeat(64));
    snapshots.addIfAbsent(original);
    insertBallot(process);
    insertBallot(process);
    var seals = new PostgresSealRepository(jdbc);
    var ballots = new PostgresBallotSetReader(jdbc);
    var outbox = new PostgresOutboxStore(jdbc);
    var service =
        new SealBallotSetService(
            snapshots,
            seals,
            ballots,
            outbox,
            new PostgresIdempotencyStore(jdbc),
            new TransactionalUnitOfWork(
                new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))),
            Clock.fixed(Instant.parse("2027-02-01T20:00:01Z"), ZoneOffset.UTC));
    var receipt =
        service.seal(new SealBallotSetCommand(UUID.randomUUID(), process, "e".repeat(64)));
    try {
      assertThat(receipt.count()).isEqualTo(2);
      assertThat(snapshots.find(process).orElseThrow().state()).isEqualTo(SnapshotState.SEALED);
      assertThat(seals.find(process).orElseThrow().manifestHash())
          .isEqualTo(receipt.manifestHash());
      assertThat(
              jdbc.queryForObject(
                  "SELECT count(*) FROM outbox_event WHERE aggregate_ref = ? AND event_type ="
                      + " 'BallotSetSealed' AND state = 'PENDING'",
                  Integer.class,
                  process))
          .isEqualTo(1);
    } finally {
      cleanSealed(process);
    }
  }

  @Test
  void aSealedProcessRejectsNewBallotsReopeningAndSecondSeals() {
    var snapshots = new PostgresSnapshotRepository(jdbc);
    var process = UUID.randomUUID();
    snapshots.addIfAbsent(snapshot(process, "f".repeat(64)));
    jdbc.update(
        "INSERT INTO ballot_seal (process_id, seal_version, manifest_hash, ballot_count,"
            + " signature, sealed_at) VALUES (?, 1, ?, 0, ?, now())",
        process,
        "1".repeat(64),
        new byte[0]);
    jdbc.update(
        "UPDATE ballot_process_snapshot SET state = 'SEALED', sealed_version = 1 WHERE process_id = ?",
        process);
    try {
      assertThatThrownBy(() -> insertBallot(process))
          .isInstanceOf(DataIntegrityViolationException.class);
      assertThatThrownBy(
              () ->
                  jdbc.update(
                      "UPDATE ballot_process_snapshot SET state = 'OPEN', sealed_version = NULL"
                          + " WHERE process_id = ?",
                      process))
          .isInstanceOf(DataAccessException.class);
      assertThatThrownBy(
              () ->
                  jdbc.update(
                      "INSERT INTO ballot_seal (process_id, seal_version, manifest_hash,"
                          + " ballot_count, signature, sealed_at) VALUES (?, 2, ?, 0, ?, now())",
                      process,
                      "2".repeat(64),
                      new byte[0]))
          .isInstanceOf(DataIntegrityViolationException.class);
    } finally {
      cleanSealed(process);
    }
  }

  @Test
  void sealTablesEnforceTheirChecksAndCarryNoIdentityColumns() {
    var columns =
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name IN"
                + " ('anonymous_ballot','ballot_seal')",
            String.class);
    assertThat(columns)
        .noneMatch(
            c ->
                c.contains("created")
                    || c.contains("actor")
                    || c.contains("citizen")
                    || c.equals("ip")
                    || c.contains("subject")
                    || c.contains("token"));
    var process = UUID.randomUUID();
    new PostgresSnapshotRepository(jdbc).addIfAbsent(snapshot(process, "9".repeat(64)));
    try {
      assertThatThrownBy(
              () ->
                  jdbc.update(
                      "INSERT INTO ballot_seal (process_id, seal_version, manifest_hash,"
                          + " ballot_count, signature, sealed_at) VALUES (?, 1, 'short', 0, ?,"
                          + " now())",
                      process,
                      new byte[0]))
          .isInstanceOf(DataIntegrityViolationException.class);
    } finally {
      cleanSealed(process);
    }
  }

  /** Leaves the shared database as found: the tests above add rows other ITs must not see. */
  private static void cleanSealed(UUID process) {
    jdbc.execute("ALTER TABLE ballot_process_snapshot DISABLE TRIGGER USER");
    jdbc.execute("ALTER TABLE anonymous_ballot DISABLE TRIGGER USER");
    jdbc.update("DELETE FROM outbox_event WHERE aggregate_ref = ?", process);
    jdbc.update("DELETE FROM idempotency_record WHERE resource_ref = ?", process);
    jdbc.update("DELETE FROM ballot_seal WHERE process_id = ?", process);
    jdbc.update("DELETE FROM anonymous_ballot WHERE process_id = ?", process);
    jdbc.update("DELETE FROM ballot_option_snapshot WHERE process_id = ?", process);
    jdbc.update("DELETE FROM ballot_process_snapshot WHERE process_id = ?", process);
    jdbc.execute("ALTER TABLE ballot_process_snapshot ENABLE TRIGGER USER");
    jdbc.execute("ALTER TABLE anonymous_ballot ENABLE TRIGGER USER");
  }
}
