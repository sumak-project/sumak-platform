package ec.gob.sumak.registry.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.registry.application.EligibilityFixtures.Direct;
import ec.gob.sumak.registry.application.EligibilityFixtures.Idempotency;
import ec.gob.sumak.registry.application.port.BatchRepository;
import ec.gob.sumak.registry.domain.BatchStatus;
import ec.gob.sumak.registry.domain.RegistryImportBatch;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Idempotent creation of a RECEIVED batch (synthetic data only). */
class RequestRegistryImportServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final String DIGEST = "a".repeat(64);

  private final Batches batches = new Batches();
  private final Idempotency idempotency = new Idempotency();
  private final RequestRegistryImportService service =
      new RequestRegistryImportService(
          batches, idempotency, new Direct(), Clock.fixed(NOW, ZoneOffset.UTC));

  private static final class Batches implements BatchRepository {
    final Map<UUID, RegistryImportBatch> byId = new HashMap<>();

    public Optional<RegistryImportBatch> findById(UUID id) {
      return Optional.ofNullable(byId.get(id));
    }

    public Optional<RegistryImportBatch> findBySourceAndKey(String source, String key) {
      return byId.values().stream()
          .filter(b -> b.sourceSystem().equals(source) && b.externalKey().equals(key))
          .findFirst();
    }

    public void add(RegistryImportBatch batch) {
      byId.put(batch.id(), batch);
    }

    public void update(RegistryImportBatch batch) {
      byId.put(batch.id(), batch);
    }
  }

  private static RequestRegistryImportCommand command(UUID id, UUID media, String digest) {
    return new RequestRegistryImportCommand(id, media, digest);
  }

  @Test
  void newCommandCreatesAReceivedBatch() {
    var media = UUID.randomUUID();
    var receipt = service.request(command(UUID.randomUUID(), media, DIGEST));
    assertThat(receipt.status()).isEqualTo(BatchStatus.RECEIVED);
    var stored = batches.byId.get(receipt.batchId());
    assertThat(stored.status()).isEqualTo(BatchStatus.RECEIVED);
    assertThat(stored.objectRef()).isEqualTo(media);
    assertThat(stored.digest()).isEqualTo(DIGEST);
    assertThat(stored.rowVersion()).isEqualTo(1);
    assertThat(batches.byId).hasSize(1);
  }

  @Test
  void replayWithSameContentReturnsTheSameBatch() {
    var id = UUID.randomUUID();
    var media = UUID.randomUUID();
    var first = service.request(command(id, media, DIGEST));
    var second = service.request(command(id, media, DIGEST));
    assertThat(second.batchId()).isEqualTo(first.batchId());
    assertThat(batches.byId).hasSize(1);
  }

  @Test
  void sameKeyWithOtherContentIsAConflict() {
    var id = UUID.randomUUID();
    var media = UUID.randomUUID();
    service.request(command(id, media, DIGEST));
    assertThatThrownBy(() -> service.request(command(id, media, "b".repeat(64))))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(() -> service.request(command(id, UUID.randomUUID(), DIGEST)))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(batches.byId).hasSize(1);
  }

  @Test
  void differentKeysCreateDifferentBatches() {
    var media = UUID.randomUUID();
    var a = service.request(command(UUID.randomUUID(), media, DIGEST));
    var b = service.request(command(UUID.randomUUID(), media, DIGEST));
    assertThat(a.batchId()).isNotEqualTo(b.batchId());
  }

  @Test
  void invalidDigestIsRejectedAndStoresNothing() {
    for (var bad : new String[] {"", "abc", "A".repeat(64), "g".repeat(64), "a".repeat(65)}) {
      assertThatThrownBy(() -> command(UUID.randomUUID(), UUID.randomUUID(), bad))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> command(UUID.randomUUID(), UUID.randomUUID(), null))
        .isInstanceOf(NullPointerException.class);
    assertThat(batches.byId).isEmpty();
  }
}
