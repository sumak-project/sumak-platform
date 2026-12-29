package ec.gob.sumak.budget.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.InstitutionalRole;
import ec.gob.sumak.budget.application.port.RoleGrant;
import ec.gob.sumak.budget.domain.BudgetAmounts;
import ec.gob.sumak.budget.domain.BudgetInvariantViolationException;
import ec.gob.sumak.budget.domain.BudgetVersionNotDraftException;
import ec.gob.sumak.budget.domain.BudgetVersionStatus;
import ec.gob.sumak.budget.domain.FiscalYearClosedException;
import ec.gob.sumak.budget.domain.FiscalYearStatus;
import ec.gob.sumak.budget.domain.FundingKind;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BudgetCommandsTest {
  private static final Instant NOW = Instant.parse("2026-12-27T10:00:00.123456789Z");

  private final InMemoryBudget store = new InMemoryBudget();
  private final Caller caller =
      new Caller(
          UUID.randomUUID(),
          List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL")));

  private final CreateFiscalYearService createYear =
      new CreateFiscalYearService(store, store, store);
  private final CreateBudgetVersionService createVersion =
      new CreateBudgetVersionService(store, store, store, store);
  private final AddFundingSourceService addSource =
      new AddFundingSourceService(store, store, store, store);
  private final AddBudgetProgramService addProgram =
      new AddBudgetProgramService(store, store, store, store);
  private final AddBudgetLineService addLine =
      new AddBudgetLineService(store, store, store, store, store, store, store, store);
  private final PublishBudgetVersionService publish =
      new PublishBudgetVersionService(
          store, store, store, store, store, Clock.fixed(NOW, ZoneOffset.UTC));
  private final CloseFiscalYearService close = new CloseFiscalYearService(store, store, store);

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  private static BudgetAmounts amounts(String codified, String committed, String accrued) {
    return new BudgetAmounts(d("0"), d(codified), d(committed), d(accrued), d("0"));
  }

  private AddBudgetLineService.Command lineCommand(
      UUID version, UUID program, UUID classifier, UUID source, BudgetAmounts amounts) {
    return new AddBudgetLineService.Command(
        version, program, classifier, source, amounts, UUID.randomUUID());
  }

  @Test
  void createsAFiscalYearAndReplaysTheSameCommandOnce() {
    var command = new CreateFiscalYearService.Command(2026, UUID.randomUUID());

    var first = createYear.execute(command, caller);
    var replay = createYear.execute(command, caller);

    assertThat(replay).isEqualTo(first);
    assertThat(store.years).hasSize(1);
    assertThat(store.years.get(first.resourceRef()).status()).isEqualTo(FiscalYearStatus.DRAFT);
    assertThat(first.version()).isEqualTo(1);
  }

  @Test
  void aSecondFiscalYearWithTheSameYearIsADuplicate() {
    createYear.execute(new CreateFiscalYearService.Command(2026, UUID.randomUUID()), caller);

    assertThatThrownBy(
            () ->
                createYear.execute(
                    new CreateFiscalYearService.Command(2026, UUID.randomUUID()), caller))
        .isInstanceOf(DuplicateEntryException.class);
  }

  @Test
  void reusingACommandIdForAnotherRequestIsAConflict() {
    var id = UUID.randomUUID();
    createYear.execute(new CreateFiscalYearService.Command(2026, id), caller);

    assertThatThrownBy(
            () -> createYear.execute(new CreateFiscalYearService.Command(2027, id), caller))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(store.years).hasSize(1);
  }

  @Test
  void idempotencyIsScopedPerAccount() {
    var id = UUID.randomUUID();
    var other =
        new Caller(
            UUID.randomUUID(),
            List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL")));
    createYear.execute(new CreateFiscalYearService.Command(2026, id), caller);

    assertThatThrownBy(
            () -> createYear.execute(new CreateFiscalYearService.Command(2027, id), caller))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(createYear.execute(new CreateFiscalYearService.Command(2027, id), other))
        .isNotNull();
    assertThat(store.years).hasSize(2);
  }

  @Test
  void createsSequentialBudgetVersions() {
    var year = store.year(2026);

    var first =
        createVersion.execute(
            new CreateBudgetVersionService.Command(year.id(), UUID.randomUUID()), caller);
    var second =
        createVersion.execute(
            new CreateBudgetVersionService.Command(year.id(), UUID.randomUUID()), caller);

    assertThat(first.sequence()).isEqualTo(1);
    assertThat(second.sequence()).isEqualTo(2);
    assertThat(store.versions.get(second.resourceRef()).status())
        .isEqualTo(BudgetVersionStatus.DRAFT);
  }

  @Test
  void unknownParentsAreNotFound() {
    assertThatThrownBy(
            () ->
                createVersion.execute(
                    new CreateBudgetVersionService.Command(UUID.randomUUID(), UUID.randomUUID()),
                    caller))
        .isInstanceOf(ReferenceNotFoundException.class);
    assertThatThrownBy(
            () ->
                publish.execute(
                    new PublishBudgetVersionService.Command(
                        UUID.randomUUID(), 1, UUID.randomUUID()),
                    caller))
        .isInstanceOf(ReferenceNotFoundException.class);
  }

  @Test
  void addsSourcesAndProgramsAndRefusesDuplicateCodes() {
    var year = store.year(2026);
    var source =
        new AddFundingSourceService.Command(
            year.id(), "TAX-1", "Synthetic tax", FundingKind.TAX, d("500.00"), UUID.randomUUID());
    var program =
        new AddBudgetProgramService.Command(
            year.id(), "P-1", "Roads", "Synthetic", null, UUID.randomUUID());

    addSource.execute(source, caller);
    addProgram.execute(program, caller);

    assertThat(store.sources).hasSize(1);
    assertThat(store.programs).hasSize(1);
    assertThatThrownBy(
            () ->
                addSource.execute(
                    new AddFundingSourceService.Command(
                        year.id(), "TAX-1", "Other", FundingKind.OTHER, d("1"), UUID.randomUUID()),
                    caller))
        .isInstanceOf(DuplicateEntryException.class);
    assertThatThrownBy(
            () ->
                addProgram.execute(
                    new AddBudgetProgramService.Command(
                        year.id(), "P-1", "Again", "", null, UUID.randomUUID()),
                    caller))
        .isInstanceOf(DuplicateEntryException.class);
  }

  @Test
  void addsALineToADraftVersion() {
    var year = store.year(2026);
    var version = store.draftVersion(year);
    var program = store.program(year, "P-1");
    var source = store.source(year, "S-1");
    var classifier = store.classifierItem();

    var result =
        addLine.execute(
            lineCommand(
                version.id(), program.id(), classifier, source.id(), amounts("100", "80", "60")),
            caller);

    assertThat(store.lines).hasSize(1);
    assertThat(result.resourceRef()).isEqualTo(store.lines.get(0).id());
  }

  @Test
  void rejectsLinesThatBreakTheInvariantBeforeTouchingTheStore() {
    assertThatThrownBy(() -> amounts("100", "80", "81"))
        .isInstanceOf(BudgetInvariantViolationException.class);
    assertThat(store.lines).isEmpty();
  }

  @Test
  void aLineNeedsKnownReferencesOfTheSameYearAndANewKey() {
    var year = store.year(2026);
    var otherYear = store.year(2027);
    var version = store.draftVersion(year);
    var program = store.program(year, "P-1");
    var source = store.source(year, "S-1");
    var classifier = store.classifierItem();
    var good = amounts("10", "1", "1");

    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(version.id(), program.id(), UUID.randomUUID(), source.id(), good),
                    caller))
        .isInstanceOf(ReferenceNotFoundException.class);
    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(version.id(), UUID.randomUUID(), classifier, source.id(), good),
                    caller))
        .isInstanceOf(ReferenceNotFoundException.class);
    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(
                        version.id(),
                        store.program(otherYear, "P-2").id(),
                        classifier,
                        source.id(),
                        good),
                    caller))
        .isInstanceOf(ReferenceMismatchException.class);
    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(
                        version.id(),
                        program.id(),
                        classifier,
                        store.source(otherYear, "S-2").id(),
                        good),
                    caller))
        .isInstanceOf(ReferenceMismatchException.class);
    addLine.execute(lineCommand(version.id(), program.id(), classifier, source.id(), good), caller);
    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(version.id(), program.id(), classifier, source.id(), good), caller))
        .isInstanceOf(DuplicateEntryException.class);
  }

  @Test
  void publishingEmitsTheEventInTheSameUnitAndRecordsTheApprover() {
    var year = store.year(2026);
    var version = store.draftVersion(year);

    var result =
        publish.execute(
            new PublishBudgetVersionService.Command(version.id(), 1, UUID.randomUUID()), caller);

    assertThat(result.version()).isEqualTo(2);
    assertThat(result.sequence()).isEqualTo(1);
    assertThat(store.versions.get(version.id()).status()).isEqualTo(BudgetVersionStatus.PUBLISHED);
    assertThat(store.approvers.get(version.id())).isEqualTo(caller.accountRef());
    assertThat(store.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.budgetVersionRef()).isEqualTo(version.id());
              assertThat(event.year()).isEqualTo(2026);
              assertThat(event.publicationVersion()).isEqualTo(1);
              assertThat(event.aggregateVersion()).isEqualTo(2);
              assertThat(event.asOf()).isEqualTo(Instant.parse("2026-12-27T10:00:00.123456Z"));
              assertThat(event.occurredAt()).isEqualTo(event.asOf());
            });
  }

  @Test
  void publishReplayStaleVersionAndSecondPublishAreHandled() {
    var year = store.year(2026);
    var version = store.draftVersion(year);
    var command = new PublishBudgetVersionService.Command(version.id(), 1, UUID.randomUUID());

    assertThatThrownBy(
            () ->
                publish.execute(
                    new PublishBudgetVersionService.Command(version.id(), 9, UUID.randomUUID()),
                    caller))
        .isInstanceOf(StaleVersionException.class);
    var first = publish.execute(command, caller);

    assertThat(publish.execute(command, caller)).isEqualTo(first);
    assertThat(store.events).hasSize(1);
    assertThatThrownBy(
            () ->
                publish.execute(
                    new PublishBudgetVersionService.Command(version.id(), 2, UUID.randomUUID()),
                    caller))
        .isInstanceOf(BudgetVersionNotDraftException.class);
    assertThat(store.events).hasSize(1);
  }

  @Test
  void aPublishedVersionRefusesNewLines() {
    var year = store.year(2026);
    var version = store.draftVersion(year);
    var program = store.program(year, "P-1");
    var source = store.source(year, "S-1");
    var classifier = store.classifierItem();
    publish.execute(
        new PublishBudgetVersionService.Command(version.id(), 1, UUID.randomUUID()), caller);

    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(
                        version.id(),
                        program.id(),
                        classifier,
                        source.id(),
                        amounts("1", "1", "1")),
                    caller))
        .isInstanceOf(BudgetVersionNotDraftException.class);
  }

  @Test
  void closingAYearRefusesEveryWriteButStillReplays() {
    var year = store.year(2026);
    var version = store.draftVersion(year);
    var program = store.program(year, "P-1");
    var source = store.source(year, "S-1");
    var classifier = store.classifierItem();
    var closeCommand = new CloseFiscalYearService.Command(year.id(), 1, UUID.randomUUID());

    var closed = close.execute(closeCommand, caller);

    assertThat(closed.version()).isEqualTo(2);
    assertThat(store.years.get(year.id()).status()).isEqualTo(FiscalYearStatus.CLOSED);
    assertThat(close.execute(closeCommand, caller)).isEqualTo(closed);
    assertThatThrownBy(
            () ->
                close.execute(
                    new CloseFiscalYearService.Command(year.id(), 2, UUID.randomUUID()), caller))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(
            () ->
                createVersion.execute(
                    new CreateBudgetVersionService.Command(year.id(), UUID.randomUUID()), caller))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(
            () ->
                addSource.execute(
                    new AddFundingSourceService.Command(
                        year.id(), "X", "x", FundingKind.TAX, d("1"), UUID.randomUUID()),
                    caller))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(
            () ->
                addProgram.execute(
                    new AddBudgetProgramService.Command(
                        year.id(), "X", "x", "", null, UUID.randomUUID()),
                    caller))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(
            () ->
                addLine.execute(
                    lineCommand(
                        version.id(),
                        program.id(),
                        classifier,
                        source.id(),
                        amounts("1", "1", "1")),
                    caller))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThatThrownBy(
            () ->
                publish.execute(
                    new PublishBudgetVersionService.Command(version.id(), 1, UUID.randomUUID()),
                    caller))
        .isInstanceOf(FiscalYearClosedException.class);
    assertThat(store.events).isEmpty();
  }

  @Test
  void closeWithAStaleVersionIsRefused() {
    var year = store.year(2026);

    assertThatThrownBy(
            () ->
                close.execute(
                    new CloseFiscalYearService.Command(year.id(), 5, UUID.randomUUID()), caller))
        .isInstanceOf(StaleVersionException.class);
  }

  @Test
  void expectedVersionsMustBePositive() {
    assertThatThrownBy(
            () -> new PublishBudgetVersionService.Command(UUID.randomUUID(), 0, UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new CloseFiscalYearService.Command(UUID.randomUUID(), 0, UUID.randomUUID()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
