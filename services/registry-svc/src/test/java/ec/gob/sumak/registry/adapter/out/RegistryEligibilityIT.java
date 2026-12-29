package ec.gob.sumak.registry.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.registry.application.CheckEligibilityCommand;
import ec.gob.sumak.registry.application.CheckEligibilityService;
import ec.gob.sumak.registry.application.IdempotencyConflictException;
import ec.gob.sumak.registry.domain.EligibilityDecision;
import ec.gob.sumak.registry.domain.NormalizedDocument;
import ec.gob.sumak.registry.domain.Purpose;
import ec.gob.sumak.registry.domain.RegistryRecord;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/** CheckEligibility over real PostgreSQL (needs Docker; synthetic values only). */
class RegistryEligibilityIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static CheckEligibilityService service;
  private static PostgresRegistryRecords records;
  private static UUID batchId;
  private final UUID rule = UUID.randomUUID();

  private static String hmac(String normalized) {
    return "c".repeat(56) + String.format("%08x", normalized.hashCode());
  }

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
    jdbc = new JdbcTemplate(ds);
    records = new PostgresRegistryRecords(jdbc);
    service =
        new CheckEligibilityService(
            records,
            new PostgresValidations(jdbc),
            new PostgresIdempotencyStore(jdbc),
            RegistryEligibilityIT::hmac,
            new TransactionalUnitOfWork(
                new TransactionTemplate(new DataSourceTransactionManager(ds))),
            Clock.systemUTC(),
            Duration.ofMinutes(5));
    batchId = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO registry_import_batch (id, source_system, external_key, object_ref, digest,"
            + " effective_date, row_count, accepted_count, status)"
            + " VALUES (?, 'SYNTHETIC', 'it', ?, ?, DATE '2026-12-01', 2, 2, 'ACTIVE')",
        batchId,
        UUID.randomUUID(),
        "a".repeat(64));
    for (var document : List.of("0000000001", "0000000002")) {
      records.addAll(
          List.of(
              RegistryRecord.create(
                  UUID.randomUUID(),
                  batchId,
                  hmac(NormalizedDocument.of(document).value()),
                  new byte[] {1},
                  new byte[] {2},
                  LocalDate.parse("1990-01-01"),
                  UUID.randomUUID(),
                  LocalDate.parse("2020-01-01"),
                  document.endsWith("2") ? LocalDate.parse("2026-01-01") : null,
                  Instant.now())));
    }
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private CheckEligibilityCommand command(String document, UUID key, String proof) {
    return new CheckEligibilityCommand(document, Purpose.VOTE, rule, proof, key);
  }

  @Test
  void allowIsPersistedAndReplayedWithoutReevaluation() {
    var key = UUID.randomUUID();
    var first = service.check(command("0000000001", key, "proof-1"));
    assertThat(first.decision()).isEqualTo(EligibilityDecision.ALLOW);
    assertThat(service.check(command("0000000001", key, "proof-1"))).isEqualTo(first);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM registry_validation WHERE request_key = ?",
                Integer.class,
                key))
        .isEqualTo(1);
  }

  @Test
  void expiredAndUnknownRecordsAreDenied() {
    assertThat(service.check(command("0000000002", UUID.randomUUID(), "p")).decision())
        .isEqualTo(EligibilityDecision.DENY);
    assertThat(service.check(command("0000000099", UUID.randomUUID(), "p")).decision())
        .isEqualTo(EligibilityDecision.DENY);
  }

  @Test
  void differentContentForTheSameKeyIsAConflict() {
    var key = UUID.randomUUID();
    service.check(command("0000000001", key, "proof-1"));
    assertThatThrownBy(() -> service.check(command("0000000001", key, "proof-2")))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void concurrentCallsWithTheSameKeyYieldOneStoredValidation() throws Exception {
    var key = UUID.randomUUID();
    try (var pool = Executors.newFixedThreadPool(4)) {
      List<Callable<EligibilityDecision>> tasks =
          java.util.stream.IntStream.range(0, 4)
              .<Callable<EligibilityDecision>>mapToObj(
                  i -> () -> service.check(command("0000000001", key, "proof-1")).decision())
              .toList();
      for (var future : pool.invokeAll(tasks)) {
        assertThat(future.get()).isEqualTo(EligibilityDecision.ALLOW);
      }
    }
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM registry_validation WHERE request_key = ?",
                Integer.class,
                key))
        .isEqualTo(1);
  }

  @Test
  void validationTableIsAppendOnlyAndConstrained() {
    var key = UUID.randomUUID();
    service.check(command("0000000001", key, "proof-1"));
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_validation SET decision = 'DENY' WHERE request_key = ?", key))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () -> jdbc.update("DELETE FROM registry_validation WHERE request_key = ?", key))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO registry_validation (id, request_key, purpose, rule_ref, decision,"
                        + " checked_at) VALUES (?, ?, 'VOTE', ?, 'ALLOW', now())",
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    rule))
        .as("ALLOW needs a registry record and an expiry")
        .isInstanceOf(DataAccessException.class);
  }
}
