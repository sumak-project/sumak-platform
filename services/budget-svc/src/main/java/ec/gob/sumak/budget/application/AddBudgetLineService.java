package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.ReferenceNotFoundException.Kind;
import ec.gob.sumak.budget.application.port.BudgetLines;
import ec.gob.sumak.budget.application.port.BudgetVersions;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.ClassifierCatalog;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.FundingSources;
import ec.gob.sumak.budget.application.port.Programs;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.BudgetAmounts;
import ec.gob.sumak.budget.domain.BudgetLine;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds a line to a DRAFT version of an open fiscal year (RF-BUDG-08, RF-BUDG-09). The program and
 * the funding source must belong to the same fiscal year; the classifier item must exist. Locks the
 * version first and the year second, the same order as publication.
 */
public final class AddBudgetLineService {
  private static final Logger LOG = LoggerFactory.getLogger(AddBudgetLineService.class);
  private static final String OPERATION = "AddBudgetLine";

  /** The amounts already satisfy the budget invariant. */
  public record Command(
      UUID budgetVersionRef,
      UUID programRef,
      UUID classifierItemRef,
      UUID fundingSourceRef,
      BudgetAmounts amounts,
      UUID commandId) {
    public Command {
      Objects.requireNonNull(budgetVersionRef, "budgetVersionRef");
      Objects.requireNonNull(programRef, "programRef");
      Objects.requireNonNull(classifierItemRef, "classifierItemRef");
      Objects.requireNonNull(fundingSourceRef, "fundingSourceRef");
      Objects.requireNonNull(amounts, "amounts");
      Objects.requireNonNull(commandId, "commandId");
    }
  }

  private final BudgetVersions versions;
  private final FiscalYears years;
  private final Programs programs;
  private final FundingSources sources;
  private final ClassifierCatalog classifier;
  private final BudgetLines lines;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;

  public AddBudgetLineService(
      BudgetVersions versions,
      FiscalYears years,
      Programs programs,
      FundingSources sources,
      ClassifierCatalog classifier,
      BudgetLines lines,
      CommandLog commands,
      UnitOfWork unitOfWork) {
    this.versions = versions;
    this.years = years;
    this.programs = programs;
    this.sources = sources;
    this.classifier = classifier;
    this.lines = lines;
    this.replay = new CommandReplay(commands, OPERATION);
    this.unitOfWork = unitOfWork;
  }

  public CommandResult execute(Command command, Caller caller) {
    return unitOfWork.execute(() -> add(command, caller));
  }

  private CommandResult add(Command command, Caller caller) {
    var version =
        versions
            .lockVersion(command.budgetVersionRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.BUDGET_VERSION));
    var year =
        years
            .lockYear(version.fiscalYearId())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.FISCAL_YEAR));
    var a = command.amounts();
    var digest =
        CommandReplay.digest(
            command.budgetVersionRef(),
            command.programRef(),
            command.classifierItemRef(),
            command.fundingSourceRef(),
            a.initial(),
            a.codified(),
            a.committed(),
            a.accrued(),
            a.paid());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    year.requireOpen();
    version.requireDraft();
    var program =
        programs
            .findProgram(command.programRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.PROGRAM));
    var source =
        sources
            .findSource(command.fundingSourceRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.FUNDING_SOURCE));
    if (!classifier.exists(command.classifierItemRef())) {
      throw new ReferenceNotFoundException(Kind.CLASSIFIER_ITEM);
    }
    if (!program.fiscalYearId().equals(year.id()) || !source.fiscalYearId().equals(year.id())) {
      throw new ReferenceMismatchException();
    }
    var line =
        BudgetLine.of(
            UUID.randomUUID(),
            version.id(),
            program.id(),
            command.classifierItemRef(),
            source.id(),
            a);
    if (!lines.insert(line)) {
      throw new DuplicateEntryException();
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("line {} added to budget version {}", line.id(), version.id());
    return replay.remember(
        caller.accountRef(), command.commandId(), digest, new CommandResult(line.id(), 1, 0));
  }
}
