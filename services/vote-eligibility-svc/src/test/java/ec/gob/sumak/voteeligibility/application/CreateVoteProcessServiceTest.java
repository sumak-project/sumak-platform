package ec.gob.sumak.voteeligibility.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import ec.gob.sumak.voteeligibility.domain.InvalidVoteProcessException;
import ec.gob.sumak.voteeligibility.domain.VoteProcessStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Use case CreateVoteProcess with in-memory ports (synthetic values only). */
class CreateVoteProcessServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final Instant OPENS = Instant.parse("2027-01-10T08:00:00Z");
  private static final Instant CLOSES = Instant.parse("2027-01-12T20:00:00Z");

  private final InMemoryStores stores = new InMemoryStores();
  private final CreateVoteProcessService service =
      new CreateVoteProcessService(
          stores.repository,
          stores.idempotency,
          stores.unitOfWork,
          Clock.fixed(NOW, ZoneOffset.UTC));

  private static CreateVoteProcessCommand command(
      UUID commandId, String title, Instant opens, Instant closes, UUID rule, UUID... programs) {
    var options =
        java.util.Arrays.stream(programs)
            .map(p -> new CreateVoteProcessCommand.OptionDraft(p, null, "Option " + p))
            .toList();
    return new CreateVoteProcessCommand(
        commandId, title, opens, closes, rule, "blind-v0", null, options);
  }

  @Test
  void createsADraftProcessAndStoresIt() {
    var receipt =
        service.create(
            command(
                UUID.randomUUID(),
                "Budget 2027",
                OPENS,
                CLOSES,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID()));
    assertThat(receipt.status()).isEqualTo(VoteProcessStatus.DRAFT);
    assertThat(receipt.rowVersion()).isEqualTo(1L);
    var stored = stores.processes.get(receipt.processId());
    assertThat(stored.options()).hasSize(2);
    assertThat(stored.createdAt()).isEqualTo(NOW);
    assertThat(stores.transactions).isEqualTo(1);
  }

  @Test
  void sameCommandAndContentReturnsTheSameProcess() {
    var id = UUID.randomUUID();
    var rule = UUID.randomUUID();
    var program = UUID.randomUUID();
    var first = service.create(command(id, "Budget 2027", OPENS, CLOSES, rule, program));
    var second = service.create(command(id, "Budget 2027", OPENS, CLOSES, rule, program));
    assertThat(second.processId()).isEqualTo(first.processId());
    assertThat(stores.processes).hasSize(1);
  }

  @Test
  void replayIgnoresTheOrderOfOptions() {
    var id = UUID.randomUUID();
    var rule = UUID.randomUUID();
    var a = UUID.randomUUID();
    var b = UUID.randomUUID();
    var first = service.create(command(id, "Budget", OPENS, CLOSES, rule, a, b));
    var second = service.create(command(id, "Budget", OPENS, CLOSES, rule, b, a));
    assertThat(second.processId()).isEqualTo(first.processId());
  }

  @Test
  void sameCommandWithOtherContentIsAConflict() {
    var id = UUID.randomUUID();
    var rule = UUID.randomUUID();
    var program = UUID.randomUUID();
    service.create(command(id, "Budget 2027", OPENS, CLOSES, rule, program));
    assertThatThrownBy(
            () -> service.create(command(id, "Other title", OPENS, CLOSES, rule, program)))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(stores.processes).hasSize(1);
  }

  @Test
  void invalidAggregateIsRejectedAndNothingIsStored() {
    var rule = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                service.create(
                    command(UUID.randomUUID(), "Budget", CLOSES, OPENS, rule, UUID.randomUUID())))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(
            () -> service.create(command(UUID.randomUUID(), "Budget", OPENS, CLOSES, rule)))
        .isInstanceOf(InvalidVoteProcessException.class);
    var duplicated = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                service.create(
                    command(
                        UUID.randomUUID(), "Budget", OPENS, CLOSES, rule, duplicated, duplicated)))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThat(stores.processes).isEmpty();
    assertThat(stores.entries).isEmpty();
  }

  @Test
  void storeFailurePropagatesAndNeverReportsSuccess() {
    stores.storeDown = true;
    assertThatThrownBy(
            () ->
                service.create(
                    command(
                        UUID.randomUUID(),
                        "Budget",
                        OPENS,
                        CLOSES,
                        UUID.randomUUID(),
                        UUID.randomUUID())))
        .isInstanceOf(VoteStoreException.class);
  }

  @Test
  void commandRejectsMissingRequiredFields() {
    assertThatThrownBy(
            () ->
                new CreateVoteProcessCommand(
                    null, "t", OPENS, CLOSES, UUID.randomUUID(), "p", null, List.of()))
        .isInstanceOf(NullPointerException.class);
  }
}
