package ec.gob.sumak.voteeligibility.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.voteeligibility.application.CreateVoteProcessCommand.OptionDraft;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessCommand.ProjectDraft;
import ec.gob.sumak.voteeligibility.domain.DurationUnit;
import ec.gob.sumak.voteeligibility.domain.InvalidVoteProcessException;
import ec.gob.sumak.voteeligibility.domain.OptionNotFoundException;
import ec.gob.sumak.voteeligibility.domain.OptionPresentation;
import ec.gob.sumak.voteeligibility.domain.ProcessText;
import ec.gob.sumak.voteeligibility.domain.ProgramTint;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProcessNotOpenException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStateException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Administration of an existing process with in-memory ports (synthetic values only). */
class ManageVoteProcessServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private final InMemoryStores stores = new InMemoryStores();
  private final ManageVoteProcessService service =
      new ManageVoteProcessService(
          stores.repository,
          stores.idempotency,
          stores.unitOfWork,
          stores.outbox,
          Clock.fixed(NOW, ZoneOffset.UTC));

  private VoteProcess stored(VoteProcessStatus status) {
    var option = VoteOption.create(UUID.randomUUID(), UUID.randomUUID(), null, "Roads", NOW);
    var draft =
        VoteProcess.draft(
            UUID.randomUUID(),
            "Budget 2027",
            Instant.parse("2027-01-10T08:00:00Z"),
            Instant.parse("2027-01-12T20:00:00Z"),
            UUID.randomUUID(),
            "blind-v0",
            null,
            List.of(option),
            NOW);
    var process = status == VoteProcessStatus.DRAFT ? draft : draft.open("c".repeat(64), NOW);
    stores.processes.put(process.id(), process);
    return process;
  }

  private static ProjectDraft project(String cost) {
    return new ProjectDraft(
        "Paving", "Rumi ñan", new BigDecimal("1.5"), DurationUnit.MONTHS, new BigDecimal(cost));
  }

  private static OptionDraft draftOption(UUID program) {
    return new OptionDraft(
        program,
        null,
        "Health",
        2,
        new OptionPresentation("Alli kawsay", "Desc es", "Desc ki", "pulse", ProgramTint.PINK, 130),
        List.of(project("75000.00")));
  }

  @Test
  void updateReplacesTextAndWindowAndBumpsTheVersion() {
    var process = stored(VoteProcessStatus.DRAFT);
    var receipt =
        service.update(
            new UpdateVoteProcessCommand(
                UUID.randomUUID(),
                process.id(),
                1L,
                "Budget 2028",
                Instant.parse("2028-01-10T08:00:00Z"),
                Instant.parse("2028-01-12T20:00:00Z"),
                new ProcessText("2028 Kullki", "Descripción", null)));

    var saved = stores.processes.get(process.id());
    assertThat(receipt.rowVersion()).isEqualTo(2L);
    assertThat(saved.title()).isEqualTo("Budget 2028");
    assertThat(saved.text().descriptionEs()).isEqualTo("Descripción");
    assertThat(stores.events)
        .extracting(e -> e.eventType())
        .containsExactly("VoteProcessContentChanged");
  }

  @Test
  void anOpenProcessCannotBeEdited() {
    var process = stored(VoteProcessStatus.OPEN);
    var command =
        new UpdateVoteProcessCommand(
            UUID.randomUUID(),
            process.id(),
            process.rowVersion(),
            "x",
            process.opensAt(),
            process.closesAt(),
            ProcessText.NONE);
    assertThatThrownBy(() -> service.update(command)).isInstanceOf(VoteProcessStateException.class);
    assertThat(stores.events).isEmpty();
  }

  @Test
  void addOptionStoresContentAndProjectsAndReturnsTheOptionId() {
    var process = stored(VoteProcessStatus.DRAFT);
    var program = UUID.randomUUID();

    var receipt =
        service.addOption(
            new AddVoteOptionCommand(UUID.randomUUID(), process.id(), 1L, draftOption(program)));

    var saved = stores.processes.get(process.id());
    var added = saved.option(receipt.optionId()).orElseThrow();
    assertThat(added.programRef()).isEqualTo(program);
    assertThat(added.presentation().tint()).isEqualTo(ProgramTint.PINK);
    assertThat(added.projects()).hasSize(1);
    assertThat(added.projects().get(0).costUsd()).isEqualByComparingTo("75000");
    assertThat(saved.rowVersion()).isEqualTo(2L);
  }

  @Test
  void aRepeatedProgramIsInvalid() {
    var process = stored(VoteProcessStatus.DRAFT);
    var program = process.options().get(0).programRef();
    assertThatThrownBy(
            () ->
                service.addOption(
                    new AddVoteOptionCommand(
                        UUID.randomUUID(), process.id(), 1L, draftOption(program))))
        .isInstanceOf(InvalidVoteProcessException.class);
  }

  @Test
  void updateOptionReplacesContentAndTheWholeProjectList() {
    var process = stored(VoteProcessStatus.DRAFT);
    var option = process.options().get(0);

    service.updateOption(
        new UpdateVoteOptionCommand(
            UUID.randomUUID(),
            process.id(),
            option.id(),
            1L,
            null,
            "Roads and transport",
            true,
            1,
            new OptionPresentation(null, "Desc", null, "car", ProgramTint.BLUE, 105),
            List.of(project("1.00"), project("2.00"))));
    var after = stores.processes.get(process.id()).option(option.id()).orElseThrow();
    assertThat(after.displayLabel()).isEqualTo("Roads and transport");
    assertThat(after.projects()).hasSize(2);

    service.updateOption(
        new UpdateVoteOptionCommand(
            UUID.randomUUID(),
            process.id(),
            option.id(),
            2L,
            null,
            "Roads and transport",
            true,
            1,
            OptionPresentation.NONE,
            List.of()));
    assertThat(stores.processes.get(process.id()).option(option.id()).orElseThrow().projects())
        .isEmpty();
  }

  @Test
  void unknownOptionIsNotFound() {
    var process = stored(VoteProcessStatus.DRAFT);
    assertThatThrownBy(
            () ->
                service.updateOption(
                    new UpdateVoteOptionCommand(
                        UUID.randomUUID(),
                        process.id(),
                        UUID.randomUUID(),
                        1L,
                        null,
                        "x",
                        true,
                        0,
                        OptionPresentation.NONE,
                        List.of())))
        .isInstanceOf(OptionNotFoundException.class);
  }

  @Test
  void disablingTheOnlyEnabledOptionIsInvalid() {
    var process = stored(VoteProcessStatus.DRAFT);
    var option = process.options().get(0);
    assertThatThrownBy(
            () ->
                service.updateOption(
                    new UpdateVoteOptionCommand(
                        UUID.randomUUID(),
                        process.id(),
                        option.id(),
                        1L,
                        null,
                        "Roads",
                        false,
                        0,
                        OptionPresentation.NONE,
                        List.of())))
        .isInstanceOf(InvalidVoteProcessException.class);
  }

  @Test
  void closeMovesAnOpenProcessToClosedWithItsEvent() {
    var process = stored(VoteProcessStatus.OPEN);
    var receipt = service.close(new CloseVoteProcessCommand(UUID.randomUUID(), process.id(), 2L));
    assertThat(receipt.status()).isEqualTo(VoteProcessStatus.CLOSED);
    assertThat(receipt.rowVersion()).isEqualTo(3L);
    assertThat(stores.events).extracting(e -> e.eventType()).containsExactly("VoteProcessClosed");
    assertThat(stores.events.get(0).payload()).contains(process.id().toString());
  }

  @Test
  void aDraftProcessCannotBeClosed() {
    var process = stored(VoteProcessStatus.DRAFT);
    assertThatThrownBy(
            () -> service.close(new CloseVoteProcessCommand(UUID.randomUUID(), process.id(), 1L)))
        .isInstanceOf(VoteProcessNotOpenException.class);
  }

  @Test
  void staleVersionAndUnknownProcessAreRefused() {
    var process = stored(VoteProcessStatus.OPEN);
    assertThatThrownBy(
            () -> service.close(new CloseVoteProcessCommand(UUID.randomUUID(), process.id(), 9L)))
        .isInstanceOf(VersionConflictException.class);
    assertThatThrownBy(
            () ->
                service.close(
                    new CloseVoteProcessCommand(UUID.randomUUID(), UUID.randomUUID(), 1L)))
        .isInstanceOf(VoteProcessNotFoundException.class);
  }

  @Test
  void theSameCommandReplaysWithoutChangingTheProcessTwice() {
    var process = stored(VoteProcessStatus.OPEN);
    var command = new CloseVoteProcessCommand(UUID.randomUUID(), process.id(), 2L);
    var first = service.close(command);
    var second = service.close(command);
    assertThat(second).isEqualTo(first);
    assertThat(stores.events).hasSize(1);
  }

  @Test
  void theSameCommandWithOtherContentIsAConflict() {
    var process = stored(VoteProcessStatus.DRAFT);
    var commandId = UUID.randomUUID();
    var program = UUID.randomUUID();
    service.addOption(new AddVoteOptionCommand(commandId, process.id(), 1L, draftOption(program)));
    assertThatThrownBy(
            () ->
                service.addOption(
                    new AddVoteOptionCommand(
                        commandId, process.id(), 1L, draftOption(UUID.randomUUID()))))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void theReplayOfAnAddedOptionReturnsTheSameOptionId() {
    var process = stored(VoteProcessStatus.DRAFT);
    var command =
        new AddVoteOptionCommand(
            UUID.randomUUID(), process.id(), 1L, draftOption(UUID.randomUUID()));
    assertThat(service.addOption(command).optionId())
        .isEqualTo(service.addOption(command).optionId());
  }
}
