package ec.gob.sumak.engagement.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Static checks of the migration and seed text (the PostgreSQL behaviour is covered by the IT). */
class EngagementSchemaTest {
  private static String resource(String path) throws IOException {
    try (var in = EngagementSchemaTest.class.getClassLoader().getResourceAsStream(path)) {
      assertThat(in).as(path).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void v1CreatesTheNewsAndMessagingTables() throws IOException {
    var sql = resource("db/migration/V1__create_engagement_schema.sql");
    for (var table :
        new String[] {
          "news_article", "news_block", "outbox_event", "inbox_event", "idempotency_record"
        }) {
      assertThat(sql).contains("CREATE TABLE " + table + " ");
    }
  }

  @Test
  void v1EnforcesTheInvariantsInTheDatabase() throws IOException {
    var sql = resource("db/migration/V1__create_engagement_schema.sql");
    assertThat(sql).contains("status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')");
    assertThat(sql).contains("status <> 'PUBLISHED' OR published_at IS NOT NULL");
    assertThat(sql).contains("kind IN ('PARAGRAPH', 'QUOTE', 'HEADING', 'BULLET')");
    assertThat(sql).contains("UNIQUE (article_id, position)");
  }

  @Test
  void v1StoresNoCitizenDataAndHasNoCrossOwnerForeignKeys() throws IOException {
    var sql = resource("db/migration/V1__create_engagement_schema.sql");
    assertThat(sql.toLowerCase())
        .doesNotContain("cedula")
        .doesNotContain("latitude")
        .doesNotContain("gps");
    assertThat(sql.split("REFERENCES", -1).length - 1).isEqualTo(1);
    assertThat(sql).contains("REFERENCES news_article (id)");
  }

  @Test
  void theSeedLivesOutsideTheDefaultMigrationLocationAndIsIdempotent() throws IOException {
    assertThat(
            EngagementSchemaTest.class
                .getClassLoader()
                .getResource("db/migration/R__seed_synthetic_news.sql"))
        .isNull();
    var seed = resource("db/seed/R__seed_synthetic_news.sql");
    assertThat(seed).contains("SYNTHETIC").contains("ON CONFLICT (id) DO NOTHING");
    assertThat(seed.split("INSERT INTO news_article", -1).length - 1).isEqualTo(1);
  }
}
