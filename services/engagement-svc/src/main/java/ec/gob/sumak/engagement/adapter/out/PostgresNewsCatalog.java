package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.port.NewsCatalog;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Read adapter of the news with their blocks. */
public final class PostgresNewsCatalog implements NewsCatalog {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresNewsCatalog.class);

  private final NewsRows rows;

  public PostgresNewsCatalog(JdbcTemplate jdbc) {
    this.rows = new NewsRows(jdbc);
  }

  @Override
  public List<NewsArticle> list(Optional<NewsStatus> status, int limit, int offset) {
    return Statements.run(
        LOG,
        "store_list_news",
        () ->
            status
                .map(
                    s ->
                        rows.load(
                            "WHERE status = ? " + NewsRows.ORDER + " LIMIT ? OFFSET ?",
                            s.name(),
                            limit,
                            offset))
                .orElseGet(
                    () -> rows.load(NewsRows.ORDER + " LIMIT ? OFFSET ?", limit, offset)));
  }

  @Override
  public Optional<NewsArticle> find(UUID id) {
    return Statements.run(
        LOG, "store_find_news", () -> rows.load("WHERE id = ?", id).stream().findFirst());
  }
}
