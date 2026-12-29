package ec.gob.sumak.budget.query;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Projects a published budget version into the read model, idempotently by event id. */
public final class ProjectBudgetPublishedService implements BudgetPublishedProjector {
  private static final Logger LOG = LoggerFactory.getLogger(ProjectBudgetPublishedService.class);
  private static final String OPERATION = "project_budget_published";

  private final ProjectionStore store;
  private final Clock clock;

  public ProjectBudgetPublishedService(ProjectionStore store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  @Override
  public ApplyOutcome project(BudgetPublishedFact fact) {
    long started = System.nanoTime();
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("Projecting event_id={} year={}", fact.eventId(), fact.year());
    try {
      ApplyOutcome outcome = store.apply(fact, clock.instant());
      var event = outcome == ApplyOutcome.APPLIED ? LOG.atInfo() : LOG.atWarn();
      event
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log(
              "Fact {} event_id={} year={} publication_version={}",
              outcome,
              fact.eventId(),
              fact.year(),
              fact.publicationVersion());
      return outcome;
    } catch (EventIntegrityException integrity) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_INTEGRITY")
          .log("Event event_id={} was seen with different content", fact.eventId());
      throw integrity;
    } catch (ProjectionStoreException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "READ_STORE_UNAVAILABLE")
          .log("Read store failed for event_id={}: {}", fact.eventId(), failure.getMessage());
      throw failure;
    }
  }
}
