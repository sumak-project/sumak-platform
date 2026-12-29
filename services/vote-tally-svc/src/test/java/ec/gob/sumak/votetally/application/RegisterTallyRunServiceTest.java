package ec.gob.sumak.votetally.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.votetally.application.port.IdempotencyEntry;
import ec.gob.sumak.votetally.application.port.IdempotencyStore;
import ec.gob.sumak.votetally.application.port.TallyRunRepository;
import ec.gob.sumak.votetally.application.port.UnitOfWork;
import ec.gob.sumak.votetally.domain.TallyRun;
import ec.gob.sumak.votetally.domain.TallyStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class RegisterTallyRunServiceTest {
  private static final String HASH = "a".repeat(64);
  private final Map<UUID, TallyRun> runs = new HashMap<>();
  private final Map<String, IdempotencyEntry> entries = new HashMap<>();
  private final RegisterTallyRunService service =
      new RegisterTallyRunService(
          new TallyRunRepository() {
            public Optional<TallyRun> findById(UUID id) {
              return Optional.ofNullable(runs.get(id));
            }

            public Optional<TallyRun> findByNaturalKey(UUID p, int s, String a) {
              return runs.values().stream()
                  .filter(r -> r.processRef().equals(p) && r.sealVersion() == s)
                  .filter(r -> r.algorithmVersion().equals(a))
                  .findFirst();
            }

            public boolean add(TallyRun run) {
              if (findByNaturalKey(run.processRef(), run.sealVersion(), run.algorithmVersion())
                  .isPresent()) {
                return false;
              }
              runs.put(run.id(), run);
              return true;
            }
          },
          new IdempotencyStore() {
            public Optional<IdempotencyEntry> find(String s, String o, UUID c) {
              return Optional.ofNullable(entries.get(s + o + c));
            }

            public boolean register(IdempotencyEntry e) {
              return entries.putIfAbsent(e.scopeKey() + e.operation() + e.commandId(), e) == null;
            }
          },
          new UnitOfWork() {
            public <T> T execute(Supplier<T> work) {
              return work.get();
            }
          },
          Clock.fixed(Instant.parse("2026-12-29T10:00:00Z"), ZoneOffset.UTC));

  private static RegisterTallyRunCommand command(UUID command, UUID process, String hash) {
    return new RegisterTallyRunCommand(command, process, 1, hash, "scoring-3-2-1.v1");
  }

  @Test
  void registersAPendingRun() {
    var receipt = service.register(command(UUID.randomUUID(), UUID.randomUUID(), HASH));
    assertThat(receipt.status()).isEqualTo(TallyStatus.PENDING);
    assertThat(runs).containsKey(receipt.tallyRunId());
  }

  @Test
  void sameCommandAndContentReplaysTheSameRun() {
    var id = UUID.randomUUID();
    var process = UUID.randomUUID();
    var first = service.register(command(id, process, HASH));
    var second = service.register(command(id, process, HASH));
    assertThat(second.tallyRunId()).isEqualTo(first.tallyRunId());
    assertThat(runs).hasSize(1);
  }

  @Test
  void sameCommandWithOtherContentIsAConflict() {
    var id = UUID.randomUUID();
    var process = UUID.randomUUID();
    service.register(command(id, process, HASH));
    assertThatThrownBy(() -> service.register(command(id, process, "b".repeat(64))))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(runs).hasSize(1);
  }

  @Test
  void anotherCommandForTheSameSealReturnsTheExistingRun() {
    var process = UUID.randomUUID();
    var first = service.register(command(UUID.randomUUID(), process, HASH));
    var second = service.register(command(UUID.randomUUID(), process, HASH));
    assertThat(second.tallyRunId()).isEqualTo(first.tallyRunId());
    assertThat(runs).hasSize(1);
  }

  @Test
  void anotherCommandForTheSameSealWithOtherInputHashIsAConflict() {
    var process = UUID.randomUUID();
    service.register(command(UUID.randomUUID(), process, HASH));
    assertThatThrownBy(() -> service.register(command(UUID.randomUUID(), process, "b".repeat(64))))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void commandRejectsMalformedInput() {
    var id = UUID.randomUUID();
    assertThatThrownBy(() -> new RegisterTallyRunCommand(id, id, 0, HASH, "v1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RegisterTallyRunCommand(id, id, 1, "XYZ", "v1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RegisterTallyRunCommand(null, id, 1, HASH, "v1"))
        .isInstanceOf(NullPointerException.class);
  }
}
