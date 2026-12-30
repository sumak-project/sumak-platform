package ec.gob.sumak.voteeligibility.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshot;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshotBuilder;
import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStateException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Use case OpenVoteProcess with in-memory ports and a fake ballot (synthetic values only). */
class OpenVoteProcessServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
  private static final String HASH = "b".repeat(64);

  private final InMemoryStores stores = new InMemoryStores();
  private final List<BallotInstallRequest> installs = new ArrayList<>();
  private RuntimeException ballotFailure;

  private final BallotSnapshotInstaller installer =
      request -> {
        installs.add(request);
        if (ballotFailure != null) {
          throw ballotFailure;
        }
      };
  private final EligibilitySnapshotBuilder builder =
      process ->
          new EligibilitySnapshot(
              "signed".getBytes(StandardCharsets.UTF_8),
              HASH,
              "key".getBytes(StandardCharsets.UTF_8));

  private final OpenVoteProcessService service =
      new OpenVoteProcessService(
          stores.repository,
          stores.idempotency,
          stores.unitOfWork,
          stores.outbox,
          builder,
          installer,
          Clock.fixed(NOW, ZoneOffset.UTC));

  private VoteProcess draft() {
    var option =
        VoteOption.create(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Park", NOW);
    var process =
        VoteProcess.draft(
            UUID.randomUUID(),
            "Budget 2027",
            Instant.parse("2027-01-10T08:00:00Z"),
            Instant.parse("2027-01-12T20:00:00Z"),
            UUID.randomUUID(),
            "blind-v0",
            null,
            List.of(option),
            NOW.minusSeconds(3600));
    stores.processes.put(process.id(), process);
    return process;
  }

  private static OpenVoteProcessCommand open(UUID commandId, VoteProcess process) {
    return new OpenVoteProcessCommand(commandId, process.id(), process.rowVersion());
  }

  @Test
  void installsTheSnapshotThenOpensTheProcessAndWritesTheEventInOneTransaction() {
    var process = draft();
    var receipt = service.open(open(UUID.randomUUID(), process));

    assertThat(receipt.status()).isEqualTo(VoteProcessStatus.OPEN);
    assertThat(receipt.rowVersion()).isEqualTo(2L);
    assertThat(receipt.snapshotHash()).isEqualTo(HASH);
    assertThat(installs).hasSize(1);
    var request = installs.get(0);
    assertThat(request.processRef()).isEqualTo(process.id());
    assertThat(request.options()).hasSize(1);
    assertThat(request.options().get(0).optionRef()).isEqualTo(process.options().get(0).id());
    assertThat(request.opensAt()).isEqualTo(process.opensAt());
    assertThat(request.snapshot().snapshotHash()).isEqualTo(HASH);
    var stored = stores.processes.get(process.id());
    assertThat(stored.status()).isEqualTo(VoteProcessStatus.OPEN);
    assertThat(stored.snapshotHash()).contains(HASH);
    assertThat(stores.events).hasSize(1);
    var event = stores.events.get(0);
    assertThat(event.eventType()).isEqualTo("VoteProcessPrepared");
    assertThat(event.aggregateType()).isEqualTo("VoteProcess");
    assertThat(event.aggregateRef()).isEqualTo(process.id());
    assertThat(event.aggregateVersion()).isEqualTo(2L);
    assertThat(event.payload())
        .contains("\"processRef\":\"" + process.id() + "\"")
        .contains("\"snapshotHash\":\"" + HASH + "\"")
        .contains("\"ruleVersion\":\"" + process.ruleRef() + "\"")
        .contains("\"version\":2");
    assertThat(stores.transactions).isEqualTo(1);
  }

  @Test
  void retryWithTheSameCommandIdIsIdempotentAndDoesNotInstallAgain() {
    var process = draft();
    var commandId = UUID.randomUUID();
    var first = service.open(open(commandId, process));
    var second = service.open(new OpenVoteProcessCommand(commandId, process.id(), 1L));

    assertThat(second).isEqualTo(first);
    assertThat(installs).hasSize(1);
    assertThat(stores.events).hasSize(1);
  }

  @Test
  void sameCommandIdForAnotherProcessIsAnIdempotencyConflict() {
    var process = draft();
    var other = draft();
    var commandId = UUID.randomUUID();
    service.open(open(commandId, process));
    assertThatThrownBy(() -> service.open(open(commandId, other)))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(installs).hasSize(1);
  }

  @Test
  void ballotRejectionLeavesTheProcessInDraftWithNoEventAndNoIdempotencyRecord() {
    var process = draft();
    ballotFailure = new BallotRejectedException("SNAPSHOT_CONFLICT");
    var command = open(UUID.randomUUID(), process);

    assertThatThrownBy(() -> service.open(command))
        .isInstanceOfSatisfying(
            BallotRejectedException.class,
            e -> assertThat(e.reason()).isEqualTo("SNAPSHOT_CONFLICT"));
    assertThat(stores.processes.get(process.id()).status()).isEqualTo(VoteProcessStatus.DRAFT);
    assertThat(stores.events).isEmpty();
    assertThat(stores.entries).isEmpty();

    ballotFailure = null;
    assertThat(service.open(command).status()).isEqualTo(VoteProcessStatus.OPEN);
  }

  @Test
  void ballotUnavailableLeavesTheProcessInDraft() {
    var process = draft();
    ballotFailure = new BallotUnavailableException();
    assertThatThrownBy(() -> service.open(open(UUID.randomUUID(), process)))
        .isInstanceOf(BallotUnavailableException.class);
    assertThat(stores.processes.get(process.id()).status()).isEqualTo(VoteProcessStatus.DRAFT);
    assertThat(stores.events).isEmpty();
  }

  @Test
  void unknownProcessIsNotFoundAndNothingIsInstalled() {
    var command = new OpenVoteProcessCommand(UUID.randomUUID(), UUID.randomUUID(), 1L);
    assertThatThrownBy(() -> service.open(command))
        .isInstanceOf(VoteProcessNotFoundException.class);
    assertThat(installs).isEmpty();
  }

  @Test
  void staleExpectedVersionIsRefusedBeforeCallingTheBallot() {
    var process = draft();
    var command = new OpenVoteProcessCommand(UUID.randomUUID(), process.id(), 7L);
    assertThatThrownBy(() -> service.open(command)).isInstanceOf(VersionConflictException.class);
    assertThat(installs).isEmpty();
  }

  @Test
  void aProcessThatIsNotDraftCannotBeOpenedAgainWithANewCommand() {
    var process = draft();
    service.open(open(UUID.randomUUID(), process));
    var opened = stores.processes.get(process.id());
    assertThatThrownBy(() -> service.open(open(UUID.randomUUID(), opened)))
        .isInstanceOf(VoteProcessStateException.class);
    assertThat(installs).hasSize(1);
  }

  @Test
  void concurrentWriterWinningTheVersionRollsBackAndSurfacesAConflict() {
    var process = draft();
    var racing =
        new OpenVoteProcessService(
            stores.repository,
            stores.idempotency,
            stores.unitOfWork,
            stores.outbox,
            builder,
            request -> {
              // another actor changes the row while the ballot call is in flight
              stores.processes.put(process.id(), process.open(HASH, NOW));
            },
            Clock.fixed(NOW, ZoneOffset.UTC));
    assertThatThrownBy(() -> racing.open(open(UUID.randomUUID(), process)))
        .isInstanceOf(VersionConflictException.class);
    assertThat(stores.events).isEmpty();
  }

  @Test
  void outboxFailureSurfacesAsStoreFailure() {
    var process = draft();
    stores.outboxDown = true;
    assertThatThrownBy(() -> service.open(open(UUID.randomUUID(), process)))
        .isInstanceOf(VoteStoreException.class);
  }
}
