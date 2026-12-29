package ec.gob.sumak.registry.application;

import ec.gob.sumak.registry.application.port.HmacKeyProvider;
import ec.gob.sumak.registry.application.port.HmacKeyUnavailableException;
import ec.gob.sumak.registry.application.port.IdempotencyEntry;
import ec.gob.sumak.registry.application.port.IdempotencyStore;
import ec.gob.sumak.registry.application.port.RegistryRecordRepository;
import ec.gob.sumak.registry.application.port.RegistryStoreException;
import ec.gob.sumak.registry.application.port.UnitOfWork;
import ec.gob.sumak.registry.application.port.ValidationRepository;
import ec.gob.sumak.registry.domain.RegistryRecord;
import ec.gob.sumak.registry.domain.RegistryValidation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for the use case tests (synthetic data only). */
final class EligibilityFixtures {
  private EligibilityFixtures() {}

  /** Deterministic stand-in for the key custody adapter; the "key" is a test constant. */
  static final class FakeHmac implements HmacKeyProvider {
    boolean unavailable;

    @Override
    public String documentHmac(String normalizedDocument) {
      if (unavailable) {
        throw new HmacKeyUnavailableException();
      }
      try {
        return HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256")
                    .digest(("test-key|" + normalizedDocument).getBytes(StandardCharsets.UTF_8)));
      } catch (java.security.NoSuchAlgorithmException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  static final class Records implements RegistryRecordRepository {
    final Map<String, RegistryRecord> byHmac = new HashMap<>();
    boolean down;

    @Override
    public void addAll(Collection<RegistryRecord> records) {
      records.forEach(r -> byHmac.put(r.documentHmac(), r));
    }

    @Override
    public Optional<RegistryRecord> findByBatchAndDocumentHmac(UUID batchId, String documentHmac) {
      return Optional.ofNullable(byHmac.get(documentHmac));
    }

    @Override
    public Optional<RegistryRecord> findLatestByDocumentHmac(String documentHmac) {
      if (down) {
        throw new RegistryStoreException(new RuntimeException("db down"));
      }
      return Optional.ofNullable(byHmac.get(documentHmac));
    }

    @Override
    public long countByBatch(UUID batchId) {
      return byHmac.size();
    }
  }

  static final class Validations implements ValidationRepository {
    final Map<UUID, RegistryValidation> byId = new HashMap<>();
    boolean failOnAdd;

    @Override
    public void add(RegistryValidation validation) {
      if (failOnAdd) {
        throw new RegistryStoreException(new RuntimeException("db down"));
      }
      byId.put(validation.id(), validation);
    }

    @Override
    public Optional<RegistryValidation> findById(UUID id) {
      return Optional.ofNullable(byId.get(id));
    }
  }

  static final class Idempotency implements IdempotencyStore {
    final Map<String, IdempotencyEntry> entries = new HashMap<>();

    private static String key(String scope, String operation, UUID id) {
      return scope + "|" + operation + "|" + id;
    }

    @Override
    public Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId) {
      return Optional.ofNullable(entries.get(key(scopeKey, operation, commandId)));
    }

    @Override
    public boolean register(IdempotencyEntry entry) {
      return entries.putIfAbsent(key(entry.scopeKey(), entry.operation(), entry.commandId()), entry)
          == null;
    }
  }

  /** Runs the work directly; rollback is simulated by the callers where it matters. */
  static final class Direct implements UnitOfWork {
    @Override
    public <T> T execute(Supplier<T> work) {
      return work.get();
    }
  }
}
