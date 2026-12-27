package ec.gob.sumak.budget.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProjectBudgetPublishedServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
  private final InMemoryProjection store = new InMemoryProjection();
  private final ProjectBudgetPublishedService service =
      new ProjectBudgetPublishedService(store, Clock.fixed(NOW, ZoneOffset.UTC));

  static BudgetPublishedFact fact(UUID eventId, long aggregateVersion, String digest) {
    return new BudgetPublishedFact(
        eventId,
        Instant.parse("2026-12-01T10:00:00Z"),
        aggregateVersion,
        BudgetPublishedParserTest.VERSION,
        2027,
        2,
        Instant.parse("2026-12-01T09:59:00Z"),
        digest);
  }

  @Test
  void firstDeliveryIsProjectedWithTheFreshnessMark() {
    var outcome = service.project(fact(UUID.randomUUID(), 1, "a"));

    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);
    PublishedBudget item = store.find(2027, 2).orElseThrow();
    assertThat(item.projectionUpdatedAt()).isEqualTo(NOW);
    assertThat(item.budgetVersionRef()).isEqualTo(BudgetPublishedParserTest.VERSION);
  }

  @Test
  void replayingTheSameEventIdChangesNothing() {
    UUID id = UUID.randomUUID();
    service.project(fact(id, 1, "a"));
    PublishedBudget before = store.find(2027, 2).orElseThrow();

    var again = service.project(fact(id, 1, "a"));

    assertThat(again).isEqualTo(ApplyOutcome.DUPLICATE);
    assertThat(store.find(2027, 2)).contains(before);
    assertThat(store.size()).isEqualTo(1);
  }

  @Test
  void anOlderFactDoesNotOverwriteANewerOne() {
    service.project(fact(UUID.randomUUID(), 5, "new"));

    var outcome = service.project(fact(UUID.randomUUID(), 4, "old"));

    assertThat(outcome).isEqualTo(ApplyOutcome.STALE);
    assertThat(store.find(2027, 2).orElseThrow().sourceVersion()).isEqualTo(5);
  }

  @Test
  void aNewerFactReplacesTheItem() {
    service.project(fact(UUID.randomUUID(), 1, "a"));

    var outcome = service.project(fact(UUID.randomUUID(), 2, "b"));

    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(store.find(2027, 2).orElseThrow().sourceVersion()).isEqualTo(2);
  }

  @Test
  void theSameEventIdWithAnotherDigestIsAnIntegrityError() {
    UUID id = UUID.randomUUID();
    service.project(fact(id, 1, "a"));
    assertThatThrownBy(() -> service.project(fact(id, 1, "tampered")))
        .isInstanceOf(EventIntegrityException.class);
  }

  @Test
  void aStoreFailureIsPropagatedForTheConsumerToRetry() {
    store.failWith(new ProjectionStoreException("unavailable", new RuntimeException()));
    assertThatThrownBy(() -> service.project(fact(UUID.randomUUID(), 1, "a")))
        .isInstanceOf(ProjectionStoreException.class);
  }
}
