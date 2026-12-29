package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.ReferenceNotFoundException.Kind;
import ec.gob.sumak.budget.application.port.BudgetPublished;
import ec.gob.sumak.budget.application.port.BudgetVersions;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.EventOutbox;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes a DRAFT budget version (RF-BUDG-16). State, idempotency record and the {@code
 * BudgetPublished} outbox event commit in one transaction; the version row is locked first, so
 * concurrent commands on one version are serialized.
 */
public final class PublishBudgetVersionService {
  private static final Logger LOG = LoggerFactory.getLogger(PublishBudgetVersionService.class);
  private static final String OPERATION = "PublishBudgetVersion";

  public record Command(UUID budgetVersionRef, long expectedVersion, UUID commandId) {
    public Command {
      Objects.requireNonNull(budgetVersionRef, "budgetVersionRef");
      Objects.requireNonNull(commandId, "commandId");
      if (expectedVersion < 1) {
        throw new IllegalArgumentException("expected_version must be positive");
      }
    }
  }

  private final BudgetVersions versions;
  private final FiscalYears years;
  private final EventOutbox outbox;
  private final CommandReplay replay;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public PublishBudgetVersionService(
      BudgetVersions versions,
      FiscalYears years,
      CommandLog commands,
      EventOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock) {
    this.versions = versions;
    this.years = years;
    this.outbox = outbox;
    this.replay = new CommandReplay(commands, OPERATION);
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public CommandResult execute(Command command, Caller caller) {
    return unitOfWork.execute(() -> publish(command, caller));
  }

  private CommandResult publish(Command command, Caller caller) {
    var version =
        versions
            .lockVersion(command.budgetVersionRef())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.BUDGET_VERSION));
    var year =
        years
            .lockYear(version.fiscalYearId())
            .orElseThrow(() -> new ReferenceNotFoundException(Kind.FISCAL_YEAR));
    var digest = CommandReplay.digest(command.budgetVersionRef(), command.expectedVersion());
    var prior = replay.replayOf(caller.accountRef(), command.commandId(), digest);
    if (prior.isPresent()) {
      return prior.get();
    }
    year.requireOpen();
    if (version.version() != command.expectedVersion()) {
      throw new StaleVersionException();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var published = version.publish(now);
    versions.savePublication(published, caller.accountRef());
    outbox.add(
        new BudgetPublished(
            UUID.randomUUID(),
            now,
            published.id(),
            published.version(),
            year.year(),
            published.number(),
            now));
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("budget version {} of year {} published", published.number(), year.year());
    return replay.remember(
        caller.accountRef(),
        command.commandId(),
        digest,
        new CommandResult(published.id(), published.version(), published.number()));
  }
}
