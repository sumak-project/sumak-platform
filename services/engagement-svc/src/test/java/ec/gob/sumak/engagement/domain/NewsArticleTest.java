package ec.gob.sumak.engagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NewsArticleTest {
  private static final Instant T0 = Instant.parse("2026-12-31T10:00:00Z");
  private static final Instant T1 = Instant.parse("2026-12-31T11:00:00Z");

  static NewsContent content() {
    return new NewsContent(
        new LocalizedText("OBRAS", "LLAKTA"),
        "drop",
        new LocalizedText("Titulo", null),
        new LocalizedText("Resumen", null),
        new LocalizedText("Direccion", null),
        List.of(
            new NewsBlock(BlockKind.PARAGRAPH, new LocalizedText("Texto", "Killkay")),
            new NewsBlock(BlockKind.QUOTE, new LocalizedText("Cita", null))));
  }

  @Test
  void aNewArticleIsADraftWithoutPublicationDate() {
    var article = NewsArticle.draft(UUID.randomUUID(), content(), T0);
    assertThat(article.status()).isEqualTo(NewsStatus.DRAFT);
    assertThat(article.publishedAt()).isEmpty();
    assertThat(article.rowVersion()).isEqualTo(1);
  }

  @Test
  void publishingSetsTheDateOnceAndBumpsTheVersion() {
    var published = NewsArticle.draft(UUID.randomUUID(), content(), T0).publish(T1);
    assertThat(published.status()).isEqualTo(NewsStatus.PUBLISHED);
    assertThat(published.publishedAt()).contains(T1);
    assertThat(published.rowVersion()).isEqualTo(2);
  }

  @Test
  void anArticleWithoutBlocksCannotBePublished() {
    var empty =
        new NewsContent(
            new LocalizedText("A", null),
            "leaf",
            new LocalizedText("T", null),
            new LocalizedText("R", null),
            new LocalizedText("D", null),
            List.of());
    var draft = NewsArticle.draft(UUID.randomUUID(), empty, T0);
    assertThatThrownBy(() -> draft.publish(T1)).isInstanceOf(NewsStateException.class);
  }

  @Test
  void onlyADraftCanBePublished() {
    var published = NewsArticle.draft(UUID.randomUUID(), content(), T0).publish(T1);
    assertThatThrownBy(() -> published.publish(T1)).isInstanceOf(NewsStateException.class);
  }

  @Test
  void aPublishedArticleCanBeRevisedKeepingItsPublicationDate() {
    var published = NewsArticle.draft(UUID.randomUUID(), content(), T0).publish(T1);
    var revised = published.revise(content(), Instant.parse("2026-12-31T12:00:00Z"));
    assertThat(revised.publishedAt()).contains(T1);
    assertThat(revised.rowVersion()).isEqualTo(3);
  }

  @Test
  void anArchivedArticleCannotChange() {
    var archived = NewsArticle.draft(UUID.randomUUID(), content(), T0).archive(T1);
    assertThat(archived.status()).isEqualTo(NewsStatus.ARCHIVED);
    assertThatThrownBy(() -> archived.revise(content(), T1)).isInstanceOf(NewsStateException.class);
    assertThatThrownBy(() -> archived.publish(T1)).isInstanceOf(NewsStateException.class);
    assertThatThrownBy(() -> archived.archive(T1)).isInstanceOf(NewsStateException.class);
  }
}
