package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.NewsArticle;
import java.util.List;

/** One page of articles; {@code nextToken} is empty on the last page. */
public record NewsPage(List<NewsArticle> items, String nextToken) {
  public NewsPage {
    items = List.copyOf(items);
  }
}
