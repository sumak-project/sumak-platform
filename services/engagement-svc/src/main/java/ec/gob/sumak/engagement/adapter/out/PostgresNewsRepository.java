package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.port.NewsRepository;
import ec.gob.sumak.engagement.domain.NewsArticle;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code news_article} and {@code news_block} over {@code sumak_engagement}. */
public final class PostgresNewsRepository implements NewsRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresNewsRepository.class);

  private final JdbcTemplate jdbc;
  private final NewsRows rows;

  public PostgresNewsRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
    this.rows = new NewsRows(jdbc);
  }

  @Override
  public Optional<NewsArticle> findById(UUID id) {
    return Statements.run(
        LOG, "store_find_news", () -> rows.load("WHERE id = ?", id).stream().findFirst());
  }

  /** Runs inside the use case transaction: article and blocks commit together. */
  @Override
  public void add(NewsArticle a) {
    Statements.run(
        LOG,
        "store_add_news",
        () -> {
          var c = a.content();
          jdbc.update(
              """
              INSERT INTO news_article (id, status, published_at, created_at, updated_at,
                row_version, tag_es, tag_ki, icon, title_es, title_ki, excerpt_es, excerpt_ki,
                author_es, author_ki)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              a.id(),
              a.status().name(),
              a.publishedAt().map(Statements::utc).orElse(null),
              Statements.utc(a.createdAt()),
              Statements.utc(a.updatedAt()),
              a.rowVersion(),
              c.tag().es(),
              c.tag().ki(),
              c.icon(),
              c.title().es(),
              c.title().ki(),
              c.excerpt().es(),
              c.excerpt().ki(),
              c.author().es(),
              c.author().ki());
          insertBlocks(a);
          return null;
        });
    LOG.atDebug().addKeyValue("operation", "store_add_news").log("news article {} added", a.id());
  }

  /**
   * Optimistic update of status, dates, texts and the complete block list. Blocks are replaced only
   * when the article row was still at the expected version; otherwise nothing is written.
   */
  @Override
  public boolean update(NewsArticle a, long expectedRowVersion) {
    return Statements.run(
        LOG,
        "store_update_news",
        () -> {
          var c = a.content();
          int changed =
              jdbc.update(
                  """
                  UPDATE news_article
                  SET status = ?, published_at = ?, updated_at = ?, row_version = ?,
                    tag_es = ?, tag_ki = ?, icon = ?, title_es = ?, title_ki = ?,
                    excerpt_es = ?, excerpt_ki = ?, author_es = ?, author_ki = ?
                  WHERE id = ? AND row_version = ?
                  """,
                  a.status().name(),
                  a.publishedAt().map(Statements::utc).orElse(null),
                  Statements.utc(a.updatedAt()),
                  a.rowVersion(),
                  c.tag().es(),
                  c.tag().ki(),
                  c.icon(),
                  c.title().es(),
                  c.title().ki(),
                  c.excerpt().es(),
                  c.excerpt().ki(),
                  c.author().es(),
                  c.author().ki(),
                  a.id(),
                  expectedRowVersion);
          if (changed == 1) {
            jdbc.update("DELETE FROM news_block WHERE article_id = ?", a.id());
            insertBlocks(a);
          }
          LOG.atDebug()
              .addKeyValue("operation", "store_update_news")
              .log("news article {} updated={}", a.id(), changed == 1);
          return changed == 1;
        });
  }

  private void insertBlocks(NewsArticle a) {
    int position = 0;
    for (var block : a.content().blocks()) {
      jdbc.update(
          "INSERT INTO news_block (id, article_id, position, kind, text_es, text_ki)"
              + " VALUES (?, ?, ?, ?, ?, ?)",
          UUID.randomUUID(),
          a.id(),
          position++,
          block.kind().name(),
          block.text().es(),
          block.text().ki());
    }
  }
}
