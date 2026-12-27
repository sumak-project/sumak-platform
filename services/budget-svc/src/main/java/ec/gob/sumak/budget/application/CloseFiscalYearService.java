package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.ReferenceNotFoundException.Kind;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Closes a fiscal year (RF-BUDG-15); afterwards every write is refused. No reopening here. */
public final class CloseFiscalYearService {
  private static final Logger LOG = LoggerFactory.getLogger(CloseFiscalYearService.class);
  private static final String OPERATION = "CloseFiscalYear";

  public record Command(UUID fiscalYearRef, long expectedVersion, UUID commandId) {
    public Command {
      Objects.requireNonNull(fiscalYearRef, "fiscalYearRef");
      Objects.requireNonNull(commandId, "commandId");
      if (expectedVersion < 1) {
        throw new IllegalArgumentException("expected_version must be positive");
      }
    }
  }

  private final FiscalYears years;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;

  public CloseFiscalYearService(FiscalYears years, CommandLog commands, UnitOfWork unitOfWork) {
    this.years = years;
    this.replay = new CommandReplay(commands, OPERATION);
    this.unitOfWork = unitOfWork;
  }

  public CommandResult execute(Command command, Caller caller) {
    return unitOfWork.execute(() -> close(command, caller));
  }

  private CommandResult close(Command command, Caller caller) {
    var year =
        years
            .lockYear(command.fiscalYearRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.FISCAL_YEAR));
    var digest = CommandReplay.digest(command.fiscalYearRef(), command.expectedVersion());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    year.requireOpen();
    if (year.version() != command.expectedVersion()) {
      throw new StaleVersionException();
    }
    var closed = year.close();
    years.saveClosed(closed);
    LOG.atInfo().addKeyValue("operation", OPERATION).log("fiscal year {} closed", closed.year());
    return replay.remember(
        caller.accountRef(),
        command.commandId(),
        digest,
        new CommandResult(closed.id(), closed.version(), 0));
  }
}
