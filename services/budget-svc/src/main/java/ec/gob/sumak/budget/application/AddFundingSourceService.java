package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.ReferenceNotFoundException.Kind;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.FundingSources;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.FundingKind;
import ec.gob.sumak.budget.domain.FundingSource;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers a funding source of an open fiscal year (RF-BUDG-02). */
public final class AddFundingSourceService {
  private static final Logger LOG = LoggerFactory.getLogger(AddFundingSourceService.class);
  private static final String OPERATION = "AddFundingSource";

  public record Command(
      UUID fiscalYearRef,
      String code,
      String name,
      FundingKind kind,
      BigDecimal estimatedAmount,
      UUID commandId) {
    public Command {
      Objects.requireNonNull(fiscalYearRef, "fiscalYearRef");
      Objects.requireNonNull(commandId, "commandId");
    }
  }

  private final FiscalYears years;
  private final FundingSources sources;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;

  public AddFundingSourceService(
      FiscalYears years, FundingSources sources, CommandLog commands, UnitOfWork unitOfWork) {
    this.years = years;
    this.sources = sources;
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
    var source =
        FundingSource.of(
            UUID.randomUUID(),
            year.id(),
            command.code(),
            command.name(),
            command.kind(),
            command.estimatedAmount());
    var digest =
        CommandReplay.digest(
            command.fiscalYearRef(),
            source.code(),
            source.name(),
            source.kind(),
            source.estimatedAmount());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    year.requireOpen();
    if (!sources.insert(source)) {
      throw new DuplicateEntryException();
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("funding source {} added to year {}", source.id(), year.year());
    return replay.remember(
        caller.accountRef(), command.commandId(), digest, new CommandResult(source.id(), 1, 0));
  }
}
