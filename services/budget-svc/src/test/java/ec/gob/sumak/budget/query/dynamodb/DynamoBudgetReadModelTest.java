package ec.gob.sumak.budget.query.dynamodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.query.ApplyOutcome;
import ec.gob.sumak.budget.query.BudgetPublishedFact;
import ec.gob.sumak.budget.query.EventIntegrityException;
import ec.gob.sumak.budget.query.ProjectionStoreException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsResponse;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

class DynamoBudgetReadModelTest {
  private static final String TABLE = "sumak_budget_read_test";
  private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
  private static final UUID EVENT = UUID.fromString("11111111-1111-4111-8111-111111111111");
  private static final UUID VERSION = UUID.fromString("22222222-2222-4222-8222-222222222222");

  private final StubDynamoDb stub = new StubDynamoDb();
  private final DynamoBudgetReadModel model = new DynamoBudgetReadModel(stub.client(), TABLE);

  private static BudgetPublishedFact fact(String digest) {
    return new BudgetPublishedFact(
        EVENT,
        Instant.parse("2026-12-01T10:00:00Z"),
        3,
        VERSION,
        2027,
        2,
        Instant.parse("2026-12-01T09:59:00Z"),
        digest);
  }

  private static TransactionCanceledException cancelled(CancellationReason... reasons) {
    return (TransactionCanceledException)
        TransactionCanceledException.builder().cancellationReasons(reasons).build();
  }

  private static CancellationReason ok() {
    return CancellationReason.builder().code("None").build();
  }

  private static CancellationReason conditionFailed(Map<String, AttributeValue> old) {
    return CancellationReason.builder().code("ConditionalCheckFailed").item(old).build();
  }

  @Test
  void writesTheInboxAndTheOverviewInOneConditionalTransaction() {
    stub.answerWith(request -> TransactWriteItemsResponse.builder().build());

    var outcome = model.apply(fact("digest"), NOW);

    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);
    var request = (TransactWriteItemsRequest) stub.requests.get(0);
    assertThat(request.transactItems()).hasSize(2);
    var inbox = request.transactItems().get(0).put();
    var overview = request.transactItems().get(1).put();
    assertThat(inbox.tableName()).isEqualTo(TABLE);
    assertThat(inbox.conditionExpression()).isEqualTo("attribute_not_exists(PK)");
    assertThat(inbox.item().get("PK").s()).isEqualTo("EVENT#budget-svc#" + EVENT);
    assertThat(inbox.item().get("SK").s()).isEqualTo("INBOX");
    assertThat(inbox.item().get("payloadDigest").s()).isEqualTo("digest");
    assertThat(overview.tableName()).isEqualTo(TABLE);
    assertThat(overview.conditionExpression())
        .isEqualTo("attribute_not_exists(PK) OR sourceVersion < :version");
    assertThat(overview.item().get("PK").s()).isEqualTo("YEAR#2027#PUBLIC_APPROVED");
    assertThat(overview.item().get("SK").s()).isEqualTo("OVERVIEW#0000000002");
    assertThat(overview.item().get("itemType").s()).isEqualTo("OVERVIEW");
    assertThat(overview.item().get("visibility").s()).isEqualTo("PUBLIC_APPROVED");
    assertThat(overview.item().get("sourceVersion").n()).isEqualTo("3");
    assertThat(overview.item().get("sourceEventId").s()).isEqualTo(EVENT.toString());
    assertThat(overview.item().get("projectionUpdatedAt").s()).isEqualTo(NOW.toString());
    assertThat(overview.item().get("deleted").bool()).isFalse();
  }

  @Test
  void aKnownEventIdWithTheSameDigestIsADuplicate() {
    var old = Map.of("payloadDigest", AttributeValue.fromS("digest"));
    stub.answerWith(
        request -> {
          throw cancelled(conditionFailed(old), ok());
        });

    assertThat(model.apply(fact("digest"), NOW)).isEqualTo(ApplyOutcome.DUPLICATE);
    assertThat(stub.requests).hasSize(1);
  }

  @Test
  void aKnownEventIdWithAnotherDigestIsAnIntegrityError() {
    var old = Map.of("payloadDigest", AttributeValue.fromS("original"));
    stub.answerWith(
        request -> {
          throw cancelled(conditionFailed(old), ok());
        });

    assertThatThrownBy(() -> model.apply(fact("tampered"), NOW))
        .isInstanceOf(EventIntegrityException.class);
  }

  @Test
  void aNewerStoredItemMakesTheFactStaleAndStillRecordsTheEvent() {
    stub.answerWith(
        request -> {
          if (request instanceof TransactWriteItemsRequest) {
            throw cancelled(ok(), conditionFailed(Map.of()));
          }
          return null;
        });

    assertThat(model.apply(fact("digest"), NOW)).isEqualTo(ApplyOutcome.STALE);
    assertThat(stub.requests).hasSize(2);
  }

  @Test
  void aTransientCancellationIsAStoreFailure() {
    stub.answerWith(
        request -> {
          throw cancelled(CancellationReason.builder().code("TransactionConflict").build(), ok());
        });

    assertThatThrownBy(() -> model.apply(fact("digest"), NOW))
        .isInstanceOf(ProjectionStoreException.class);
  }

  @Test
  void aClientFailureIsAStoreFailure() {
    stub.answerWith(
        request -> {
          throw SdkClientException.create("connection refused");
        });

    assertThatThrownBy(() -> model.apply(fact("digest"), NOW))
        .isInstanceOf(ProjectionStoreException.class);
  }

  private static Map<String, AttributeValue> overviewItem(long version) {
    return Map.ofEntries(
        Map.entry("PK", AttributeValue.fromS("YEAR#2027#PUBLIC_APPROVED")),
        Map.entry("SK", AttributeValue.fromS("OVERVIEW#" + "%010d".formatted(version))),
        Map.entry("year", AttributeValue.fromN("2027")),
        Map.entry("budgetVersionRef", AttributeValue.fromS(VERSION.toString())),
        Map.entry("publicationVersion", AttributeValue.fromN(Long.toString(version))),
        Map.entry("publishedAt", AttributeValue.fromS("2026-12-01T09:59:00Z")),
        Map.entry("sourceEventId", AttributeValue.fromS(EVENT.toString())),
        Map.entry("sourceVersion", AttributeValue.fromN("3")),
        Map.entry("projectionUpdatedAt", AttributeValue.fromS(NOW.toString())),
        Map.entry("deleted", AttributeValue.fromBool(false)));
  }

  @Test
  void readsTheVersionsOfAYearByPartitionKeyAndPrefix() {
    stub.answerWith(
        request ->
            QueryResponse.builder().items(List.of(overviewItem(1), overviewItem(2))).build());

    var found = model.findByYear(2027);

    assertThat(found).hasSize(2);
    assertThat(found.get(1).publicationVersion()).isEqualTo(2);
    assertThat(found.get(0).budgetVersionRef()).isEqualTo(VERSION);
    var query = (QueryRequest) stub.requests.get(0);
    assertThat(query.tableName()).isEqualTo(TABLE);
    assertThat(query.keyConditionExpression()).isEqualTo("PK = :pk AND begins_with(SK, :prefix)");
    assertThat(query.expressionAttributeValues().get(":pk").s())
        .isEqualTo("YEAR#2027#PUBLIC_APPROVED");
    assertThat(query.expressionAttributeValues().get(":prefix").s()).isEqualTo("OVERVIEW#");
  }

  @Test
  void followsThePaginationOfTheQuery() {
    stub.answerWith(
        request -> {
          var query = (QueryRequest) request;
          return query.exclusiveStartKey().isEmpty()
              ? QueryResponse.builder()
                  .items(List.of(overviewItem(1)))
                  .lastEvaluatedKey(Map.of("PK", AttributeValue.fromS("x")))
                  .build()
              : QueryResponse.builder().items(List.of(overviewItem(2))).build();
        });

    assertThat(model.findByYear(2027)).hasSize(2);
  }

  @Test
  void skipsTombstonedItems() {
    var tombstone = new java.util.HashMap<>(overviewItem(1));
    tombstone.put("deleted", AttributeValue.fromBool(true));
    stub.answerWith(
        request -> QueryResponse.builder().items(List.of(tombstone, overviewItem(2))).build());

    assertThat(model.findByYear(2027)).extracting("publicationVersion").containsExactly(2L);
  }

  @Test
  void readsOneVersionByKey() {
    stub.answerWith(request -> GetItemResponse.builder().item(overviewItem(2)).build());

    assertThat(model.find(2027, 2)).isPresent();
    var get = (GetItemRequest) stub.requests.get(0);
    assertThat(get.key().get("PK").s()).isEqualTo("YEAR#2027#PUBLIC_APPROVED");
    assertThat(get.key().get("SK").s()).isEqualTo("OVERVIEW#0000000002");
  }

  @Test
  void aMissingVersionIsEmpty() {
    stub.answerWith(request -> GetItemResponse.builder().build());
    assertThat(model.find(2027, 9)).isEmpty();
  }

  @Test
  void aReadFailureIsAStoreFailure() {
    stub.answerWith(
        request -> {
          throw SdkClientException.create("timeout");
        });
    assertThatThrownBy(() -> model.findByYear(2027)).isInstanceOf(ProjectionStoreException.class);
  }
}
