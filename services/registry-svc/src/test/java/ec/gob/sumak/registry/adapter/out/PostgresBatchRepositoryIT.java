package ec.gob.sumak.registry.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.registry.application.port.RegistryStoreException;
import ec.gob.sumak.registry.domain.BatchStatus;
import ec.gob.sumak.registry.domain.RegistryImportBatch;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** PostgresBatchRepository round trip over real PostgreSQL (needs Docker; synthetic values). */
class PostgresBatchRepositoryIT {
  private static PostgreSQLContainer<?> postgres;
  private static PostgresBatchRepository repository;
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
    repository = new PostgresBatchRepository(new JdbcTemplate(ds));
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static RegistryImportBatch received(String key) {
    return RegistryImportBatch.receive(
        UUID.randomUUID(),
        "registry-import-ingress",
        key,
        UUID.randomUUID(),
        "d".repeat(64),
        LocalDate.parse("2026-12-29"),
        NOW);
  }

  @Test
  void roundTripKeepsEveryColumnIncludingLease() {
    var batch = received(UUID.randomUUID().toString());
    repository.add(batch);
    var leased = batch.claim("worker-1", NOW.plusSeconds(1), Duration.ofMinutes(5));
    repository.update(leased);
    var stored = repository.findById(batch.id()).orElseThrow();
    assertThat(stored.status()).isEqualTo(BatchStatus.RECEIVED);
    assertThat(stored.claimedBy()).contains("worker-1");
    assertThat(stored.leaseUntil()).contains(NOW.plusSeconds(1).plus(Duration.ofMinutes(5)));
    assertThat(stored.attempts()).isEqualTo(1);
    assertThat(stored.rowVersion()).isEqualTo(2);
    assertThat(stored.objectRef()).isEqualTo(batch.objectRef());
    assertThat(stored.digest()).isEqualTo(batch.digest());
    assertThat(stored.effectiveDate()).isEqualTo(batch.effectiveDate());
  }

  @Test
  void rejectedBatchKeepsItsReasonCode() {
    var batch = received(UUID.randomUUID().toString());
    repository.add(batch);
    var rejected =
        batch
            .validated(10, 8, 2, NOW.plusSeconds(1))
            .rejected("COUNT_MISMATCH", NOW.plusSeconds(2));
    repository.update(batch.validated(10, 8, 2, NOW.plusSeconds(1)));
    repository.update(rejected);
    var stored = repository.findById(batch.id()).orElseThrow();
    assertThat(stored.status()).isEqualTo(BatchStatus.REJECTED);
    assertThat(stored.rejectReason()).contains("COUNT_MISMATCH");
    assertThat(stored.rowCount()).isEqualTo(10);
  }

  @Test
  void findBySourceAndKeyFindsTheBatch() {
    var key = UUID.randomUUID().toString();
    var batch = received(key);
    repository.add(batch);
    assertThat(repository.findBySourceAndKey("registry-import-ingress", key))
        .map(RegistryImportBatch::id)
        .contains(batch.id());
    assertThat(repository.findBySourceAndKey("registry-import-ingress", "missing")).isEmpty();
  }

  @Test
  void staleUpdateIsRefused() {
    var batch = received(UUID.randomUUID().toString());
    repository.add(batch);
    var first = batch.claim("w1", NOW.plusSeconds(1), Duration.ofMinutes(5));
    repository.update(first);
    assertThatThrownBy(() -> repository.update(first)).isInstanceOf(RegistryStoreException.class);
  }
}
