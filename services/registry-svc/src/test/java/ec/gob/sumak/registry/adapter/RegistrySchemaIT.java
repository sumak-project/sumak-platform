package ec.gob.sumak.registry.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** V1 and V3 constraints over real PostgreSQL (needs Docker; synthetic values only). */
class RegistrySchemaIT {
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

  private static UUID batch(String key, int rows, int accepted, int rejected) {
    var id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO registry_import_batch (id, source_system, external_key, object_ref, digest,"
            + " effective_date, row_count, accepted_count, rejected_count)"
            + " VALUES (?, 'SYNTHETIC', ?, ?, ?, DATE '2026-12-01', ?, ?, ?)",
        id,
        key,
        UUID.randomUUID(),
        "a".repeat(64),
        rows,
        accepted,
        rejected);
    return id;
  }

  private static void record(UUID batchId, String hmac, String from, String until) {
    jdbc.update(
        "INSERT INTO registry_record (id, batch_id, document_hmac, document_cipher, name_cipher,"
            + " birth_date, parish_ref, valid_from, valid_until)"
            + " VALUES (?, ?, ?, ?, ?, DATE '1990-01-01', ?, ?::date, ?::date)",
        UUID.randomUUID(),
        batchId,
        hmac,
        new byte[] {1},
        new byte[] {2},
        UUID.randomUUID(),
        from,
        until);
  }

  @Test
  void batchDefaultsToReceived() {
    batch("defaults", 0, 0, 0);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM registry_import_batch WHERE external_key = 'defaults'",
                String.class))
        .isEqualTo("RECEIVED");
  }

  @Test
  void sourceAndKeyAreUnique() {
    batch("dup", 1, 1, 0);
    assertThatThrownBy(() -> batch("dup", 1, 1, 0))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void countsAreChecked() {
    assertThatThrownBy(() -> batch("neg", -1, 0, 0))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> batch("over", 3, 2, 2))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void documentIsUniquePerBatchAndWindowIsChecked() {
    var id = batch("records", 2, 2, 0);
    record(id, "c".repeat(64), "2026-12-01", null);
    assertThatThrownBy(() -> record(id, "c".repeat(64), "2026-12-01", null))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> record(id, "d".repeat(64), "2026-12-01", "2026-11-30"))
        .isInstanceOf(DataIntegrityViolationException.class);
    record(batch("records-2", 1, 1, 0), "c".repeat(64), "2026-12-01", "2026-12-31");
  }

  @Test
  void recordRequiresAnExistingBatch() {
    assertThatThrownBy(() -> record(UUID.randomUUID(), "e".repeat(64), "2026-12-01", null))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void v3LeaseColumnsDefaultToNoLeaseAndZeroAttempts() {
    batch("lease-defaults", 0, 0, 0);
    var row =
        jdbc.queryForMap(
            "SELECT claimed_by, lease_until, attempts, reject_reason FROM registry_import_batch"
                + " WHERE external_key = 'lease-defaults'");
    assertThat(row.get("claimed_by")).isNull();
    assertThat(row.get("lease_until")).isNull();
    assertThat(row.get("reject_reason")).isNull();
    assertThat(row.get("attempts")).isEqualTo(0);
  }

  @Test
  void v3LeaseChecksHoldOverPostgres() {
    batch("lease-ok", 0, 0, 0);
    jdbc.update(
        "UPDATE registry_import_batch SET claimed_by = 'worker-1', lease_until = now(),"
            + " attempts = 1 WHERE external_key = 'lease-ok'");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_import_batch SET claimed_by = 'w', lease_until = NULL"
                        + " WHERE external_key = 'lease-ok'"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_import_batch SET attempts = -1 WHERE external_key = 'lease-ok'"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_import_batch SET status = 'VALIDATED'"
                        + " WHERE external_key = 'lease-ok'"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_import_batch SET reject_reason = 'COUNT_MISMATCH'"
                        + " WHERE external_key = 'lease-ok'"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void v3KeyIdAndCipherVersionAreNullableAndPaired() {
    var id = batch("key-id", 1, 1, 0);
    record(id, "f".repeat(64), "2026-12-01", null);
    assertThat(
            jdbc.queryForObject(
                "SELECT key_id FROM registry_record WHERE document_hmac = ?",
                String.class,
                "f".repeat(64)))
        .isNull();
    jdbc.update(
        "UPDATE registry_record SET key_id = 'key-1', cipher_version = 1"
            + " WHERE document_hmac = ?",
        "f".repeat(64));
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_record SET cipher_version = NULL WHERE document_hmac = ?",
                    "f".repeat(64)))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE registry_record SET cipher_version = 0 WHERE document_hmac = ?",
                    "f".repeat(64)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
