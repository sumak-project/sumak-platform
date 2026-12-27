package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.FiscalYear;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Opens a fiscal year (RF-BUDG-01). The calendar year is unique. */
public final class CreateFiscalYearService {
  private static final Logger LOG = LoggerFactory.getLogger(CreateFiscalYearService.class);
  private static final String OPERATION = "CreateFiscalYear";

  /** {@code year} is validated by the domain. */
  public record Command(int year, UUID commandId) {
    public Command {
      Objects.requireNonNull(commandId, "commandId");
    }
  }

  private final FiscalYears years;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;

  public CreateFiscalYearService(FiscalYears years, CommandLog commands, UnitOfWork unitOfWork) {
    this.years = years;
    this.replay = new CommandReplay(commands, OPERATION);
    this.unitOfWork = unitOfWork;
  }

  public CommandResult execute(Command command, Caller caller) {
    return unitOfWork.execute(() -> create(command, caller));
  }

  private CommandResult create(Command command, Caller caller) {
    var digest = CommandReplay.digest(command.year());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    var year = FiscalYear.open(UUID.randomUUID(), command.year());
    if (!years.insert(year)) {
      throw new DuplicateEntryException();
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("fiscal year {} created as {}", year.year(), year.id());
    return replay.remember(
        caller.accountRef(),
        command.commandId(),
        digest,
        new CommandResult(year.id(), year.version(), 0));
  }
}
