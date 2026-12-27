package ec.gob.sumak.budget.query.dynamodb;

import ec.gob.sumak.budget.query.BudgetPublishedFact;
import ec.gob.sumak.budget.query.PublishedBudget;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/** Key and attribute layout of the read-model items (docs/10_Datos/budget-svc.md, part B). */
final class ReadItems {
  static final String OVERVIEW_PREFIX = "OVERVIEW#";
  private static final String VISIBILITY = "PUBLIC_APPROVED";
  private static final String PRODUCER = "budget-svc";
  private static final int SCHEMA_VERSION = 1;

  private ReadItems() {}

  static String yearKey(int year) {
    return "YEAR#" + year + "#" + VISIBILITY;
  }

  /** Zero padded so the sort key orders versions numerically. */
  static String overviewSort(long publicationVersion) {
    return OVERVIEW_PREFIX + "%010d".formatted(publicationVersion);
  }

  static Map<String, AttributeValue> overviewKey(int year, long publicationVersion) {
    return Map.of(
        "PK", AttributeValue.fromS(yearKey(year)),
        "SK", AttributeValue.fromS(overviewSort(publicationVersion)));
  }

  static Map<String, AttributeValue> overview(BudgetPublishedFact fact, Instant projectedAt) {
    var item = new HashMap<>(overviewKey(fact.year(), fact.publicationVersion()));
    item.put("itemType", s("OVERVIEW"));
    item.put("sourceVersion", n(fact.aggregateVersion()));
    item.put("sourceEventId", s(fact.eventId().toString()));
    item.put("projectionUpdatedAt", s(projectedAt.toString()));
    item.put("visibility", s(VISIBILITY));
    item.put("schemaVersion", n(SCHEMA_VERSION));
    item.put("deleted", AttributeValue.fromBool(false));
    item.put("year", n(fact.year()));
    item.put("budgetVersion", s(Long.toString(fact.publicationVersion())));
    item.put("budgetVersionRef", s(fact.budgetVersionRef().toString()));
    item.put("publicationVersion", n(fact.publicationVersion()));
    item.put("publishedAt", s(fact.publishedAt().toString()));
    return item;
  }

  static Map<String, AttributeValue> inbox(BudgetPublishedFact fact, Instant processedAt) {
    return Map.of(
        "PK", s("EVENT#" + PRODUCER + "#" + fact.eventId()),
        "SK", s("INBOX"),
        "itemType", s("INBOX"),
        "producer", s(PRODUCER),
        "eventId", s(fact.eventId().toString()),
        "payloadDigest", s(fact.digest()),
        "schemaVersion", n(SCHEMA_VERSION),
        "processedAt", s(processedAt.toString()));
  }

  static boolean isTombstone(Map<String, AttributeValue> item) {
    AttributeValue deleted = item.get("deleted");
    return deleted != null && Boolean.TRUE.equals(deleted.bool());
  }

  static PublishedBudget toPublishedBudget(Map<String, AttributeValue> item) {
    return new PublishedBudget(
        Integer.parseInt(item.get("year").n()),
        UUID.fromString(item.get("budgetVersionRef").s()),
        Long.parseLong(item.get("publicationVersion").n()),
        Instant.parse(item.get("publishedAt").s()),
        UUID.fromString(item.get("sourceEventId").s()),
        Long.parseLong(item.get("sourceVersion").n()),
        Instant.parse(item.get("projectionUpdatedAt").s()));
  }

  private static AttributeValue s(String value) {
    return AttributeValue.fromS(value);
  }

  private static AttributeValue n(long value) {
    return AttributeValue.fromN(Long.toString(value));
  }
}
