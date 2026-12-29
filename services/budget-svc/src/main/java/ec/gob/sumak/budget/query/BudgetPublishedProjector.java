package ec.gob.sumak.budget.query;

/** Use case seen by the Kafka consumer. */
public interface BudgetPublishedProjector {
  ApplyOutcome project(BudgetPublishedFact fact);
}
