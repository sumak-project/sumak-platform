package ec.gob.sumak.engagement.application.port;

import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read side of the news (owner: engagement-svc only). */
public interface NewsCatalog {
  /** Articles in the status (all when empty), newest first, {@code limit} from {@code offset}. */
  List<NewsArticle> list(Optional<NewsStatus> status, int limit, int offset);

  Optional<NewsArticle> find(UUID id);
}
