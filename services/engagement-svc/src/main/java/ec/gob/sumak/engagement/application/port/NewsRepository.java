package ec.gob.sumak.engagement.application.port;

import ec.gob.sumak.engagement.domain.NewsArticle;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the news aggregate and its blocks (owner: engagement-svc only). */
public interface NewsRepository {
  Optional<NewsArticle> findById(UUID id);

  /** Stores a new article with its blocks; a duplicate id is a store failure. */
  void add(NewsArticle article);

  /**
   * Stores the changed article, only if its stored row version is still {@code
   * expectedRowVersion}. Returns false when it changed meanwhile.
   */
  boolean update(NewsArticle article, long expectedRowVersion);
}
