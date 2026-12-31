package ec.gob.sumak.engagement.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.NewsBlock;
import ec.gob.sumak.engagement.domain.NewsContent;
import ec.gob.sumak.engagement.domain.NewsStateException;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Use cases over in-memory ports; synthetic values only. */
class NewsServicesTest {
  private final InMemoryStores stores = new InMemoryStores();
  private final Clock clock =
      Clock.fixed(Instant.parse("2026-12-31T10:00:00Z"), ZoneOffset.UTC);
  private final CreateNewsService creation =
      new CreateNewsService(stores.repository, stores.idempotency, stores.unitOfWork, clock);
  private final ManageNewsService management =
      new ManageNewsService(
          stores.repository, stores.idempotency, stores.unitOfWork, stores.outbox, clock);
  private final NewsQueryService queries = new NewsQueryService(stores.catalog);

  static NewsContent content(String title) {
    return new NewsContent(
        new LocalizedText("OBRAS", null),
        "drop",
        new LocalizedText(title, null),
        new LocalizedText("Resumen", null),
        new LocalizedText("Direccion", null),
        List.of(new NewsBlock(BlockKind.PARAGRAPH, new LocalizedText("Texto", null))));
  }

  private NewsReceipt created(String title) {
    return creation.create(new CreateNewsCommand(UUID.randomUUID(), content(title)));
  }

  @Test
  void createStoresADraftAndIsIdempotent() {
    var command = new CreateNewsCommand(UUID.randomUUID(), content("T"));
    var first = creation.create(command);
    var again = creation.create(command);
    assertThat(again).isEqualTo(first);
    assertThat(first.status()).isEqualTo(NewsStatus.DRAFT);
    assertThat(stores.articles).hasSize(1);
  }

  @Test
  void reusingACommandIdWithOtherContentIsAConflict() {
    var id = UUID.randomUUID();
    creation.create(new CreateNewsCommand(id, content("A")));
    assertThatThrownBy(() -> creation.create(new CreateNewsCommand(id, content("B"))))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void publishMovesTheArticleAndWritesOneEventInTheSameTransaction() {
    var draft = created("T");
    int before = stores.transactions;
    var receipt =
        management.publish(
            new PublishNewsCommand(UUID.randomUUID(), draft.newsId(), draft.rowVersion()));
    assertThat(receipt.status()).isEqualTo(NewsStatus.PUBLISHED);
    assertThat(receipt.rowVersion()).isEqualTo(draft.rowVersion() + 1);
    assertThat(stores.events).hasSize(1);
    assertThat(stores.events.get(0).eventType()).isEqualTo("NewsPublished");
    assertThat(stores.transactions).isEqualTo(before + 1);
  }

  @Test
  void aRepeatedPublishCommandIsReplayedWithoutASecondEvent() {
    var draft = created("T");
    var command = new PublishNewsCommand(UUID.randomUUID(), draft.newsId(), draft.rowVersion());
    var first = management.publish(command);
    assertThat(management.publish(command)).isEqualTo(first);
    assertThat(stores.events).hasSize(1);
  }

  @Test
  void aStaleVersionIsRejectedAndNothingChanges() {
    var draft = created("T");
    assertThatThrownBy(
            () ->
                management.publish(
                    new PublishNewsCommand(UUID.randomUUID(), draft.newsId(), 99)))
        .isInstanceOf(VersionConflictException.class);
    assertThat(stores.articles.get(draft.newsId()).status()).isEqualTo(NewsStatus.DRAFT);
    assertThat(stores.events).isEmpty();
  }

  @Test
  void updateReplacesTheContentOfAPublishedArticle() {
    var draft = created("T");
    var published =
        management.publish(
            new PublishNewsCommand(UUID.randomUUID(), draft.newsId(), draft.rowVersion()));
    var updated =
        management.update(
            new UpdateNewsCommand(
                UUID.randomUUID(), draft.newsId(), published.rowVersion(), content("New")));
    assertThat(updated.status()).isEqualTo(NewsStatus.PUBLISHED);
    assertThat(stores.articles.get(draft.newsId()).content().title().es()).isEqualTo("New");
    assertThat(stores.events.get(1).eventType()).isEqualTo("NewsContentChanged");
  }

  @Test
  void anArchivedArticleRejectsFurtherChanges() {
    var draft = created("T");
    var archived =
        management.archive(
            new ArchiveNewsCommand(UUID.randomUUID(), draft.newsId(), draft.rowVersion()));
    assertThatThrownBy(
            () ->
                management.update(
                    new UpdateNewsCommand(
                        UUID.randomUUID(), draft.newsId(), archived.rowVersion(), content("X"))))
        .isInstanceOf(NewsStateException.class);
  }

  @Test
  void anUnknownArticleIsNotFound() {
    assertThatThrownBy(
            () ->
                management.publish(new PublishNewsCommand(UUID.randomUUID(), UUID.randomUUID(), 1)))
        .isInstanceOf(NewsNotFoundException.class);
  }

  @Test
  void publishedReadsNeverReturnADraftOrArchivedArticle() {
    var draft = created("Draft");
    var other = created("Live");
    management.publish(new PublishNewsCommand(UUID.randomUUID(), other.newsId(), 1));
    var archivedDraft = created("Gone");
    management.archive(new ArchiveNewsCommand(UUID.randomUUID(), archivedDraft.newsId(), 1));

    assertThat(queries.listPublished(10, "").items())
        .extracting(a -> a.id())
        .containsExactly(other.newsId());
    assertThatThrownBy(() -> queries.getPublished(draft.newsId()))
        .isInstanceOf(NewsNotFoundException.class);
    assertThatThrownBy(() -> queries.getPublished(archivedDraft.newsId()))
        .isInstanceOf(NewsNotFoundException.class);
    assertThat(queries.get(draft.newsId()).status()).isEqualTo(NewsStatus.DRAFT);
    assertThat(queries.list(Optional.empty(), 10, "").items()).hasSize(3);
  }

  @Test
  void pagesAreBoundedAndChainedByTheToken() {
    for (int i = 0; i < 3; i++) {
      created("T" + i);
    }
    var first = queries.list(Optional.empty(), 2, "");
    assertThat(first.items()).hasSize(2);
    assertThat(first.nextToken()).isEqualTo("2");
    var second = queries.list(Optional.empty(), 2, first.nextToken());
    assertThat(second.items()).hasSize(1);
    assertThat(second.nextToken()).isEmpty();
    assertThatThrownBy(() -> queries.list(Optional.empty(), 0, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> queries.list(Optional.empty(), 51, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> queries.list(Optional.empty(), 5, "abc"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
