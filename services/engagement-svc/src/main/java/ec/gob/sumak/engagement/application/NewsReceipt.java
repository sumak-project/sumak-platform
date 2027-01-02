package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.util.UUID;

/** Outcome of a command. */
public record NewsReceipt(UUID newsId, NewsStatus status, long rowVersion) {
  static NewsReceipt of(NewsArticle article) {
    return new NewsReceipt(article.id(), article.status(), article.rowVersion());
  }
}
