package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.ReferenceNotFoundException.Kind;
import ec.gob.sumak.budget.application.port.BudgetVersions;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.BudgetVersion;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Creates the next DRAFT budget version of an open fiscal year (RF-BUDG-01). */
public final class CreateBudgetVersionService {
  private static final Logger LOG = LoggerFactory.getLogger(CreateBudgetVersionService.class);
  private static final String OPERATION = "CreateBudgetVersion";

  public record Command(UUID fiscalYearRef, UUID commandId) {
    public Command {
      Objects.requireNonNull(fiscalYearRef, "fiscalYearRef");
      Objects.requireNonNull(commandId, "commandId");
    }
  }

  private final FiscalYears years;
  private final BudgetVersions versions;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;

  public CreateBudgetVersionService(
      FiscalYears years, BudgetVersions versions, CommandLog commands, UnitOfWork unitOfWork) {
    this.years = years;
    this.versions = versions;
    this.replay = new CommandReplay(commands, OPERATION);
    this.unitOfWork = unitOfWork;
  }

  public CommandResult execute(Command command, Caller caller) {
    return unitOfWork.execute(() -> create(command, caller));
  }

  private CommandResult create(Command command, Caller caller) {
    var year =
        years
            .lockYear(command.fiscalYearRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.FISCAL_YEAR));
    var digest = CommandReplay.digest(command.fiscalYearRef());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    year.requireOpen();
    var version = BudgetVersion.draft(UUID.randomUUID(), year.id(), versions.nextNumber(year.id()));
    versions.insert(version);
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("budget version {} of year {} created", version.number(), year.year());
    return replay.remember(
        caller.accountRef(),
        command.commandId(),
        digest,
        new CommandResult(version.id(), version.version(), version.number()));
  }
}
