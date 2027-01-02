package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.engagement.v1.ListNewsResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Response types of the engagement contract, built from engagement-svc messages. An empty optional
 * Kichwa text becomes {@code null}; nothing is truncated or invented.
 */
final class EngagementViews {

  record LocalizedText(String es, String ki) {}

  record Block(String kind, LocalizedText text) {}

  record Content(
      LocalizedText tag,
      String icon,
      LocalizedText title,
      LocalizedText excerpt,
      LocalizedText author,
      List<Block> blocks) {}

  record Article(
      String newsId,
      String status,
      Content content,
      Instant publishedAt,
      Instant updatedAt,
      int rowVersion) {}

  record Page(List<Article> items, String nextPageToken) {}

  record Command(String newsId, String status, int rowVersion) {}

  private EngagementViews() {}

  static Article article(NewsView source) {
    var c = source.getContent();
    return new Article(
        source.getNewsId(),
        source.getStatus(),
        new Content(
            text(c.getTag()),
            c.getIcon(),
            text(c.getTitle()),
            text(c.getExcerpt()),
            text(c.getAuthor()),
            c.getBlocksList().stream()
                .map(b -> new Block(b.getKind().toUpperCase(Locale.ROOT), text(b.getText())))
                .toList()),
        source.hasPublishedAt() ? Wire.instant(source.getPublishedAt()) : null,
        // A missing time is not replaced by the epoch; the non-null field fails.
        source.hasUpdatedAt() ? Wire.instant(source.getUpdatedAt()) : null,
        Wire.version(source.getRowVersion()));
  }

  static Page page(ListNewsResponse source) {
    return new Page(
        source.getItemsList().stream().map(EngagementViews::article).toList(),
        source.getNextPageToken().isEmpty() ? null : source.getNextPageToken());
  }

  static Command command(NewsCommandResponse source) {
    return new Command(
        source.getNewsId(), source.getStatus(), Wire.version(source.getRowVersion()));
  }

  private static LocalizedText text(ec.gob.sumak.contracts.engagement.v1.LocalizedText source) {
    return new LocalizedText(source.getEs(), source.getKi().isEmpty() ? null : source.getKi());
  }
}
