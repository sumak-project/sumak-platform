package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsBlock;
import ec.gob.sumak.engagement.domain.NewsContent;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Loads articles with their ordered blocks (two statements, no per-article query). */
final class NewsRows {
  static final String ORDER = "ORDER BY COALESCE(published_at, created_at) DESC, id";

  private final JdbcTemplate jdbc;

  NewsRows(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** {@code tail} is the WHERE/ORDER/LIMIT text; every value travels as a bind argument. */
  List<NewsArticle> load(String tail, Object... args) {
    var heads =
        jdbc.query(
            "SELECT id, status, published_at, created_at, updated_at, row_version, tag_es, tag_ki,"
                + " icon, title_es, title_ki, excerpt_es, excerpt_ki, author_es, author_ki"
                + " FROM news_article "
                + tail,
            (rs, row) -> new Head(rs),
            args);
    if (heads.isEmpty()) {
      return List.of();
    }
    var ids = heads.stream().map(Head::id).toArray(UUID[]::new);
    Map<UUID, List<NewsBlock>> blocks = new HashMap<>();
    jdbc.query(
        con -> {
          var statement =
              con.prepareStatement(
                  "SELECT article_id, kind, text_es, text_ki FROM news_block"
                      + " WHERE article_id = ANY (?) ORDER BY article_id, position");
          statement.setArray(1, con.createArrayOf("uuid", ids));
          return statement;
        },
        rs -> {
          blocks
              .computeIfAbsent(rs.getObject("article_id", UUID.class), k -> new ArrayList<>())
              .add(
                  new NewsBlock(
                      BlockKind.valueOf(rs.getString("kind")),
                      new LocalizedText(rs.getString("text_es"), rs.getString("text_ki"))));
        });
    return heads.stream().map(h -> h.article(blocks.getOrDefault(h.id(), List.of()))).toList();
  }

  private record Head(
      UUID id,
      NewsStatus status,
      Instant publishedAt,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion,
      LocalizedText tag,
      String icon,
      LocalizedText title,
      LocalizedText excerpt,
      LocalizedText author) {
    Head(ResultSet rs) throws SQLException {
      this(
          rs.getObject("id", UUID.class),
          NewsStatus.valueOf(rs.getString("status")),
          instant(rs, "published_at"),
          instant(rs, "created_at"),
          instant(rs, "updated_at"),
          rs.getLong("row_version"),
          new LocalizedText(rs.getString("tag_es"), rs.getString("tag_ki")),
          rs.getString("icon"),
          new LocalizedText(rs.getString("title_es"), rs.getString("title_ki")),
          new LocalizedText(rs.getString("excerpt_es"), rs.getString("excerpt_ki")),
          new LocalizedText(rs.getString("author_es"), rs.getString("author_ki")));
    }

    NewsArticle article(List<NewsBlock> blocks) {
      return NewsArticle.restore(
          id,
          new NewsContent(tag, icon, title, excerpt, author, blocks),
          status,
          publishedAt,
          createdAt,
          updatedAt,
          rowVersion);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
      var value = rs.getObject(column, java.time.OffsetDateTime.class);
      return value == null ? null : value.toInstant();
    }
  }
}
