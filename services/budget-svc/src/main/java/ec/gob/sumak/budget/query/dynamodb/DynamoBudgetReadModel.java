package ec.gob.sumak.budget.query.dynamodb;

import ec.gob.sumak.budget.query.ApplyOutcome;
import ec.gob.sumak.budget.query.BudgetPublishedFact;
import ec.gob.sumak.budget.query.EventIntegrityException;
import ec.gob.sumak.budget.query.ProjectionStore;
import ec.gob.sumak.budget.query.ProjectionStoreException;
import ec.gob.sumak.budget.query.PublishedBudget;
import ec.gob.sumak.budget.query.PublishedBudgetReader;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/**
 * DynamoDB adapter of the read model (docs/10_Datos/budget-svc.md, part B): one dedicated table,
 * OVERVIEW items keyed {@code YEAR#<year>#PUBLIC_APPROVED} / {@code OVERVIEW#<version>}, and the
 * INBOX control item written in the same transaction so a replay has no second effect. The table is
 * created by infrastructure code, never by the service.
 */
public final class DynamoBudgetReadModel implements ProjectionStore, PublishedBudgetReader {
  private static final Logger LOG = LoggerFactory.getLogger(DynamoBudgetReadModel.class);
  private static final String CONDITION_FAILED = "ConditionalCheckFailed";

  private final DynamoDbClient client;
  private final String table;

  public DynamoBudgetReadModel(DynamoDbClient client, String table) {
    this.client = client;
    this.table = table;
  }

  @Override
  public ApplyOutcome apply(BudgetPublishedFact fact, Instant projectedAt) {
    var inbox =
        Put.builder()
            .tableName(table)
            .item(ReadItems.inbox(fact, projectedAt))
            .conditionExpression("attribute_not_exists(PK)")
            .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
            .build();
    var overview =
        Put.builder()
            .tableName(table)
            .item(ReadItems.overview(fact, projectedAt))
            .conditionExpression("attribute_not_exists(PK) OR sourceVersion < :version")
            .expressionAttributeValues(
                Map.of(":version", AttributeValue.fromN(Long.toString(fact.aggregateVersion()))))
            .build();
    try {
      client.transactWriteItems(
          TransactWriteItemsRequest.builder()
              .transactItems(
                  TransactWriteItem.builder().put(inbox).build(),
                  TransactWriteItem.builder().put(overview).build())
              .build());
      return ApplyOutcome.APPLIED;
    } catch (TransactionCanceledException cancelled) {
      return resolveCancellation(fact, projectedAt, cancelled);
    } catch (SdkException failure) {
      throw storeFailure("write", failure);
    }
  }

  private ApplyOutcome resolveCancellation(
      BudgetPublishedFact fact, Instant projectedAt, TransactionCanceledException cancelled) {
    var reasons = cancelled.cancellationReasons();
    if (reasons.size() == 2 && CONDITION_FAILED.equals(reasons.get(0).code())) {
      AttributeValue stored = reasons.get(0).item().get("payloadDigest");
      if (stored == null || !fact.digest().equals(stored.s())) {
        throw new EventIntegrityException("event id already processed with another digest");
      }
      return ApplyOutcome.DUPLICATE;
    }
    if (reasons.size() == 2 && CONDITION_FAILED.equals(reasons.get(1).code())) {
      recordStaleEvent(fact, projectedAt);
      return ApplyOutcome.STALE;
    }
    throw storeFailure("write", cancelled);
  }

  /** The newer item stays; the event id is remembered so a replay is a duplicate. */
  private void recordStaleEvent(BudgetPublishedFact fact, Instant projectedAt) {
    try {
      client.putItem(
          PutItemRequest.builder()
              .tableName(table)
              .item(ReadItems.inbox(fact, projectedAt))
              .conditionExpression("attribute_not_exists(PK)")
              .build());
    } catch (ConditionalCheckFailedException alreadyRecorded) {
      LOG.atDebug()
          .addKeyValue("operation", "project_budget_published")
          .log("Stale event_id={} was already recorded", fact.eventId());
    } catch (SdkException failure) {
      throw storeFailure("write", failure);
    }
  }

  @Override
  public List<PublishedBudget> findByYear(int year) {
    var found = new ArrayList<PublishedBudget>();
    Map<String, AttributeValue> start = Map.of();
    try {
      do {
        var request =
            QueryRequest.builder()
                .tableName(table)
                .keyConditionExpression("PK = :pk AND begins_with(SK, :prefix)")
                .expressionAttributeValues(
                    Map.of(
                        ":pk", AttributeValue.fromS(ReadItems.yearKey(year)),
                        ":prefix", AttributeValue.fromS(ReadItems.OVERVIEW_PREFIX)));
        if (!start.isEmpty()) {
          request.exclusiveStartKey(start);
        }
        QueryResponse page = client.query(request.build());
        page.items().stream()
            .filter(item -> !ReadItems.isTombstone(item))
            .map(ReadItems::toPublishedBudget)
            .forEach(found::add);
        start = page.lastEvaluatedKey();
      } while (!start.isEmpty());
    } catch (SdkException failure) {
      throw storeFailure("read", failure);
    }
    return found;
  }

  @Override
  public Optional<PublishedBudget> find(int year, long publicationVersion) {
    try {
      var response =
          client.getItem(
              GetItemRequest.builder()
                  .tableName(table)
                  .key(ReadItems.overviewKey(year, publicationVersion))
                  .build());
      return response.hasItem() && !response.item().isEmpty()
          ? Optional.of(response.item())
              .filter(item -> !ReadItems.isTombstone(item))
              .map(ReadItems::toPublishedBudget)
          : Optional.empty();
    } catch (SdkException failure) {
      throw storeFailure("read", failure);
    }
  }

  private static ProjectionStoreException storeFailure(String what, Throwable failure) {
    LOG.atWarn()
        .addKeyValue("operation", "read_store_" + what)
        .addKeyValue("error_code", "READ_STORE_FAILED")
        .log("DynamoDB {} failed: {}", what, failure.getClass().getSimpleName());
    return new ProjectionStoreException("read store " + what + " failed", failure);
  }
}
