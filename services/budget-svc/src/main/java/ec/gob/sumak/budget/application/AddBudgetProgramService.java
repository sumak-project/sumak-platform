package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.ReferenceNotFoundException.Kind;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.Programs;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.BudgetProgram;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers a program of an open fiscal year (RF-BUDG-11 grouping, structure only). */
public final class AddBudgetProgramService {
  private static final Logger LOG = LoggerFactory.getLogger(AddBudgetProgramService.class);
  private static final String OPERATION = "AddBudgetProgram";

  /** {@code parishRef} is optional (null). */
  public record Command(
      UUID fiscalYearRef,
      String code,
      String name,
      String description,
      UUID parishRef,
      UUID commandId) {
    public Command {
      Objects.requireNonNull(fiscalYearRef, "fiscalYearRef");
      Objects.requireNonNull(commandId, "commandId");
    }
  }

  private final FiscalYears years;
  private final Programs programs;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;

  public AddBudgetProgramService(
      FiscalYears years, Programs programs, CommandLog commands, UnitOfWork unitOfWork) {
    this.years = years;
    this.programs = programs;
    this.replay = new CommandReplay(commands, OPERATION);
    this.unitOfWork = unitOfWork;
  }

  public CommandResult execute(Command command, Caller caller) {
    return unitOfWork.execute(() -> add(command, caller));
  }

  private CommandResult add(Command command, Caller caller) {
    var year =
        years
            .lockYear(command.fiscalYearRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.FISCAL_YEAR));
    var program =
        BudgetProgram.of(
            UUID.randomUUID(),
            year.id(),
            command.code(),
            command.name(),
            command.description(),
            command.parishRef());
    var digest =
        CommandReplay.digest(
            command.fiscalYearRef(),
            program.code(),
            program.name(),
            program.description(),
            program.parishRef());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    year.requireOpen();
    if (!programs.insert(program)) {
      throw new DuplicateEntryException();
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("program {} added to year {}", program.id(), year.year());
    return replay.remember(
        caller.accountRef(), command.commandId(), digest, new CommandResult(program.id(), 1, 0));
  }
}
