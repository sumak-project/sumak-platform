package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.NewsCatalog;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Query side: lists and reads articles. Changes nothing. The administrator reads see every status;
 * the published reads can never return a DRAFT or ARCHIVED article, whatever the caller asks.
 */
public final class NewsQueryService {
  static final int MAX_PAGE_SIZE = 50;
  private static final Logger LOG = LoggerFactory.getLogger(NewsQueryService.class);

  private final NewsCatalog catalog;

  public NewsQueryService(NewsCatalog catalog) {
    this.catalog = catalog;
  }

  public NewsPage list(Optional<NewsStatus> status, int pageSize, String pageToken) {
    return page(status, pageSize, pageToken);
  }

  public NewsPage listPublished(int pageSize, String pageToken) {
    return page(Optional.of(NewsStatus.PUBLISHED), pageSize, pageToken);
  }

  public NewsArticle get(UUID id) {
    return catalog.find(id).orElseThrow(() -> notFound(id));
  }

  public NewsArticle getPublished(UUID id) {
    return catalog
        .find(id)
        .filter(article -> article.status() == NewsStatus.PUBLISHED)
        .orElseThrow(() -> notFound(id));
  }

  private NewsPage page(Optional<NewsStatus> status, int pageSize, String pageToken) {
    if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("page size out of range");
    }
    int offset = offset(pageToken);
    var rows = catalog.list(status, pageSize + 1, offset);
    boolean more = rows.size() > pageSize;
    var items = more ? rows.subList(0, pageSize) : rows;
    LOG.atDebug()
        .addKeyValue("operation", "list_news")
        .log("{} news articles listed", items.size());
    return new NewsPage(items, more ? Integer.toString(offset + pageSize) : "");
  }

  private static int offset(String token) {
    if (token == null || token.isEmpty()) {
      return 0;
    }
    try {
      int value = Integer.parseInt(token);
      if (value < 0) {
        throw new IllegalArgumentException("invalid page token");
      }
      return value;
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("invalid page token", invalid);
    }
  }

  private static NewsNotFoundException notFound(UUID id) {
    LOG.atWarn()
        .addKeyValue("operation", "get_news")
        .addKeyValue("error_code", "NEWS_NOT_FOUND")
        .log("news article {} not found", id);
    return new NewsNotFoundException();
  }
}
