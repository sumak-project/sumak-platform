package ec.gob.sumak.engagement.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsBlock;
import ec.gob.sumak.engagement.domain.NewsContent;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** V1 schema, the repository, the catalog and the opt-in synthetic seed (needs Docker). */
class NewsPersistenceIT {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresNewsRepository repository;
  private static PostgresNewsCatalog catalog;

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure()
        .dataSource(ds)
        .locations("classpath:db/migration", "classpath:db/seed")
        .load()
        .migrate();
    jdbc = new JdbcTemplate(ds);
    repository = new PostgresNewsRepository(jdbc);
    catalog = new PostgresNewsCatalog(jdbc);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static NewsContent content(String title, int blocks) {
    var list =
        java.util.stream.IntStream.range(0, blocks)
            .mapToObj(i -> new NewsBlock(BlockKind.PARAGRAPH, new LocalizedText("p" + i, null)))
            .toList();
    return new NewsContent(
        new LocalizedText("OBRAS", "LLAKTA"),
        "drop",
        new LocalizedText(title, "Ki"),
        new LocalizedText("Resumen", null),
        new LocalizedText("Direccion", null),
        list);
  }

  @Test
  void theSeedGivesTheFiveMobileArticles() {
    var published = catalog.list(Optional.of(NewsStatus.PUBLISHED), 10, 0);
    assertThat(published).hasSizeGreaterThanOrEqualTo(5);
    // Other tests add articles; the seed article is addressed by its fixed id.
    var first =
        catalog.find(UUID.fromString("f2000000-0000-4000-8000-000000000001")).orElseThrow();
    assertThat(first.content().title().es()).contains("Agua Potable");
    assertThat(first.content().title().ki()).isNotBlank();
    assertThat(first.content().icon()).isEqualTo("drop");
    assertThat(first.content().blocks()).hasSize(7);
    assertThat(first.content().blocks().get(1).kind()).isEqualTo(BlockKind.QUOTE);
    assertThat(first.content().blocks().get(2).kind()).isEqualTo(BlockKind.HEADING);
    assertThat(first.publishedAt()).isPresent();
  }

  @Test
  void storesReadsAndUpdatesAnArticleWithOptimisticVersioning() {
    var draft = NewsArticle.draft(UUID.randomUUID(), content("Titulo", 2), NOW);
    repository.add(draft);
    var read = repository.findById(draft.id()).orElseThrow();
    assertThat(read.status()).isEqualTo(NewsStatus.DRAFT);
    assertThat(read.content().blocks()).hasSize(2);
    assertThat(read.content().title().ki()).isEqualTo("Ki");

    var published = read.publish(NOW.plusSeconds(60));
    assertThat(repository.update(published, 99)).isFalse();
    assertThat(repository.update(published, read.rowVersion())).isTrue();

    var revised = published.revise(content("Nuevo", 1), NOW.plusSeconds(120));
    assertThat(repository.update(revised, published.rowVersion())).isTrue();
    var after = repository.findById(draft.id()).orElseThrow();
    assertThat(after.content().blocks()).hasSize(1);
    assertThat(after.publishedAt()).contains(NOW.plusSeconds(60));
    assertThat(after.rowVersion()).isEqualTo(3);
  }

  @Test
  void theDatabaseRejectsAPublishedArticleWithoutDateAndABadBlockKind() {
    var id = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO news_article (id, status, tag_es, icon, title_es, excerpt_es, author_es)"
                        + " VALUES (?, 'PUBLISHED', 't', 'drop', 'T', 'E', 'A')",
                    id))
        .isInstanceOf(DataIntegrityViolationException.class);
    var draft = NewsArticle.draft(UUID.randomUUID(), content("T", 1), NOW);
    repository.add(draft);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO news_block (id, article_id, position, kind, text_es)"
                        + " VALUES (?, ?, 9, 'IMAGE', 'x')",
                    UUID.randomUUID(),
                    draft.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void listsPageThroughTheCatalog() {
    var all = catalog.list(Optional.empty(), 100, 0);
    var firstTwo = catalog.list(Optional.empty(), 2, 0);
    var next = catalog.list(Optional.empty(), 2, 2);
    assertThat(firstTwo).hasSize(2);
    assertThat(next.get(0).id()).isEqualTo(all.get(2).id());
    assertThat(List.of(all.get(0).id(), all.get(1).id()))
        .containsExactlyElementsOf(firstTwo.stream().map(NewsArticle::id).toList());
  }
}
