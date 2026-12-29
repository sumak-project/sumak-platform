package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.IdempotencyEntry;
import ec.gob.sumak.voteeligibility.application.port.IdempotencyStore;
import ec.gob.sumak.voteeligibility.application.port.UnitOfWork;
import ec.gob.sumak.voteeligibility.application.port.VoteProcessRepository;
import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for unit and gRPC contract tests. */
public final class InMemoryStores {
  public final Map<UUID, VoteProcess> processes = new HashMap<>();
  public final Map<String, IdempotencyEntry> entries = new HashMap<>();
  public boolean storeDown;
  public int transactions;

  public final VoteProcessRepository repository =
      new VoteProcessRepository() {
        @Override
        public Optional<VoteProcess> findById(UUID id) {
          return Optional.ofNullable(processes.get(id));
        }

        @Override
        public void add(VoteProcess process) {
          if (storeDown) {
            throw new VoteStoreException(new RuntimeException("down"));
          }
          processes.put(process.id(), process);
        }
      };

  public final IdempotencyStore idempotency =
      new IdempotencyStore() {
        @Override
        public Optional<IdempotencyEntry> find(String scope, String operation, UUID commandId) {
          return Optional.ofNullable(entries.get(scope + operation + commandId));
        }

        @Override
        public boolean register(IdempotencyEntry entry) {
          return entries.putIfAbsent(
                  entry.scopeKey() + entry.operation() + entry.commandId(), entry)
              == null;
        }
      };

  public final UnitOfWork unitOfWork =
      new UnitOfWork() {
        @Override
        public <T> T execute(Supplier<T> work) {
          transactions++;
          return work.get();
        }
      };
}
