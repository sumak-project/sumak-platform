package ec.gob.sumak.works.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import ec.gob.sumak.works.domain.WorkProfile;
import ec.gob.sumak.works.domain.WorkStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Create, update and progress commands: idempotency, scope, versions and outbox facts. */
class ManageWorkServiceTest {
  private final InMemoryWorks store = new InMemoryWorks();
  private final UUID parish = UUID.randomUUID();
  private final UUID program = UUID.randomUUID();
  private final UUID line = UUID.randomUUID();
  private final Caller global =
      new Caller(
          UUID.randomUUID(),
          List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL")));
  private final ManageWorkService service =
      new ManageWorkService(
          store,
          store,
          store,
          store,
          Clock.fixed(Instant.parse("2026-12-31T10:00:00Z"), ZoneOffset.UTC),
          UUID::randomUUID);

  private WorkSpec spec(String cup) {
    return new WorkSpec(
        "Obra",
        null,
        parish,
        new WorkProfile(
            cup,
            "Descripcion",
            null,
            null,
            program,
            line,
            null,
            "Centro",
            null,
            "Vialidad",
            null,
            "ROAD",
            2026,
            LocalDate.parse("2026-05-25"),
            LocalDate.parse("2026-08-25"),
            new BigDecimal("22000.00"),
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            "Ing. Perez",
            0,
            false));
  }

  @Test
  void createStoresADraftAndEmitsOneFact() {
    var result =
        service.create(new ManageWorkCommands.Create(UUID.randomUUID(), spec("C1")), global);

    assertThat(store.works.get(result.workRef()).status()).isEqualTo(WorkStatus.DRAFT);
    assertThat(store.changes)
        .singleElement()
        .satisfies(e -> assertThat(e.change()).isEqualTo("CREATED"));
  }

  @Test
  void createReplayReturnsTheSameWorkAndAChangedBodyConflicts() {
    var id = UUID.randomUUID();
    var first = service.create(new ManageWorkCommands.Create(id, spec("C1")), global);
    var replay = service.create(new ManageWorkCommands.Create(id, spec("C1")), global);

    assertThat(replay.workRef()).isEqualTo(first.workRef());
    assertThat(store.works).hasSize(1);
    assertThatThrownBy(() -> service.create(new ManageWorkCommands.Create(id, spec("C2")), global))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void aDuplicateCupIsRefused() {
    service.create(new ManageWorkCommands.Create(UUID.randomUUID(), spec("C1")), global);
    assertThatThrownBy(
            () ->
                service.create(
                    new ManageWorkCommands.Create(UUID.randomUUID(), spec("C1")), global))
        .isInstanceOf(DuplicateCupException.class);
  }

  @Test
  void aCallerWithoutTheParishScopeCannotCreate() {
    var other =
        new Caller(
            UUID.randomUUID(),
            List.of(
                new RoleGrant(
                    InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
                    "GEO:" + UUID.randomUUID())));
    assertThatThrownBy(
            () ->
                service.create(new ManageWorkCommands.Create(UUID.randomUUID(), spec("C1")), other))
        .isInstanceOf(ec.gob.sumak.works.application.port.CallerRejectedException.class);
    assertThat(store.works).isEmpty();
  }

  @Test
  void updateChecksTheExpectedVersion() {
    var created =
        service.create(new ManageWorkCommands.Create(UUID.randomUUID(), spec("C1")), global);
    assertThatThrownBy(
            () ->
                service.update(
                    new ManageWorkCommands.Update(
                        UUID.randomUUID(), created.workRef(), 9, spec("C1")),
                    global))
        .isInstanceOf(StaleWorkVersionException.class);
    var updated =
        service.update(
            new ManageWorkCommands.Update(UUID.randomUUID(), created.workRef(), 1, spec("C1")),
            global);
    assertThat(updated.version()).isEqualTo(2);
  }

  @Test
  void progressOnADraftIsRefusedAndOnAPublishedWorkMovesStatus() {
    var created =
        service.create(new ManageWorkCommands.Create(UUID.randomUUID(), spec("C1")), global);
    assertThatThrownBy(
            () ->
                service.updateProgress(
                    new ManageWorkCommands.Progress(
                        UUID.randomUUID(), created.workRef(), 1, BigDecimal.TEN, BigDecimal.TEN, 1),
                    global))
        .isInstanceOf(ec.gob.sumak.works.domain.WorkNotPublishedException.class);

    var published =
        store.works.get(created.workRef()).publish(null, Instant.parse("2026-12-31T10:00:00Z"));
    store.works.put(published.id(), published);
    var result =
        service.updateProgress(
            new ManageWorkCommands.Progress(
                UUID.randomUUID(),
                created.workRef(),
                published.version(),
                new BigDecimal("45"),
                new BigDecimal("60"),
                1),
            global);

    assertThat(store.works.get(result.workRef()).status()).isEqualTo(WorkStatus.IN_PROGRESS);
    assertThat(store.changes.getLast().change()).isEqualTo("PROGRESS_UPDATED");
  }

  @Test
  void unknownWorkIsNotFound() {
    assertThatThrownBy(
            () ->
                service.update(
                    new ManageWorkCommands.Update(
                        UUID.randomUUID(), UUID.randomUUID(), 1, spec("C1")),
                    global))
        .isInstanceOf(WorkNotFoundException.class);
  }
}
