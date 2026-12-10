package ec.gob.sumak.config.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.config.ConfigServiceApplication;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: effective-date queries against PostgreSQL, run as the runtime role. Synthetic
 * data only.
 */
@Testcontainers
class ConfigEffectiveDateQueryIT {

  private static final Instant FIRST_FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant SECOND_FROM = Instant.parse("2026-07-01T12:00:00.000005Z");
  private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
  private static final Instant PUBLISHED_AT = Instant.parse("2026-05-01T08:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static PostgresConfigurationParameterRepository parameters;
  private static PostgresConfigurationPublicationStore store;
  private static ConfigurationQueryService service;

  @BeforeAll
  static void migrateAndConnectAsRuntime() throws Exception {
    ConfigDatabase.bootstrapRoles(POSTGRES);
    ConfigDatabase.migrate(POSTGRES);
    var dataSource =
        new DriverManagerDataSource(
            ConfigDatabase.url(POSTGRES),
            ConfigDatabase.RUNTIME_USER,
            ConfigDatabase.RUNTIME_PASSWORD);
    parameters = new PostgresConfigurationParameterRepository(dataSource);
    store = new PostgresConfigurationPublicationStore(dataSource);
    service = new ConfigurationQueryService(store, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void defaultProfileExposesTheQueryService() {
    try (var application =
        new SpringApplicationBuilder(ConfigServiceApplication.class)
            .run(
                "--server.port=0",
                "--CONFIG_DB_URL=" + ConfigDatabase.url(POSTGRES),
                "--CONFIG_DB_USERNAME=" + ConfigDatabase.RUNTIME_USER,
                "--CONFIG_DB_PASSWORD=" + ConfigDatabase.RUNTIME_PASSWORD)) {
      assertThat(application.getBean(ConfigurationRevisionQuery.class))
          .isInstanceOf(PostgresConfigurationPublicationStore.class);
      assertThat(
              application
                  .getBean(ConfigurationQueryService.class)
                  .configuration(List.of("synthetic.absent"), null))
          .isEmpty();
    }
  }

  @Test
  void intervalBoundariesAreHalfOpen() throws SQLException {
    var key = "synthetic.boundary";
    register(key);
    var first = publish(key, 0, FIRST_FROM);
    var second = publish(key, 1, SECOND_FROM);
    var superseded = first.supersededAt(SECOND_FROM);
    var before = rows(key);

    for (Instant instant :
        List.of(FIRST_FROM.minus(1, ChronoUnit.MICROS), FIRST_FROM.minusNanos(1))) {
      assertThat(service.effectiveRule(key, instant)).as(instant.toString()).isEmpty();
      assertThat(service.configuration(List.of(key), instant)).isEmpty();
    }
    for (Instant instant :
        List.of(
            FIRST_FROM, NOW, SECOND_FROM.minus(1, ChronoUnit.MICROS), SECOND_FROM.minusNanos(1))) {
      assertThat(service.effectiveRule(key, instant)).as(instant.toString()).contains(superseded);
      assertThat(service.configuration(List.of(key), instant)).containsExactly(superseded);
    }
    for (Instant instant : List.of(SECOND_FROM, SECOND_FROM.plusNanos(1))) {
      assertThat(service.effectiveRule(key, instant)).as(instant.toString()).contains(second);
      assertThat(service.configuration(List.of(key), instant)).containsExactly(second);
    }
    assertThat(service.configuration(List.of(key), null)).containsExactly(superseded);
    assertThat(rows(key)).isEqualTo(before);
  }

  @Test
  void resultCarriesTheStoredRevisionFields() {
    var key = "synthetic.fields";
    register(key);
    var first = publish(key, 0, FIRST_FROM);
    publish(key, 1, SECOND_FROM);

    var result = service.effectiveRule(key, NOW).orElseThrow();

    assertThat(result.revisionId()).isEqualTo(first.revisionId());
    assertThat(result.ruleKey()).isEqualTo(key);
    assertThat(result.version()).isEqualTo(1);
    assertThat(result.value()).isEqualTo(new ParameterValue.IntegerValue(1));
    assertThat(result.status()).isEqualTo(ConfigurationRuleStatus.SUPERSEDED);
    assertThat(result.effectiveFrom()).isEqualTo(FIRST_FROM);
    assertThat(result.effectiveUntil()).isEqualTo(SECOND_FROM);
  }

  @Test
  void keysAreFilteredAndOrderedAndKeysWithoutARevisionInForceAreOmitted() {
    var charlie = published("synthetic.filter.c", FIRST_FROM);
    var alpha = published("synthetic.filter.a", FIRST_FROM);
    var bravo = published("synthetic.filter.b", FIRST_FROM);
    published("synthetic.filter.future", SECOND_FROM);
    register("synthetic.filter.empty");

    assertThat(
            service.configuration(
                List.of(
                    charlie.ruleKey(),
                    alpha.ruleKey(),
                    "synthetic.filter.future",
                    "synthetic.filter.empty",
                    "synthetic.filter.unknown",
                    "x' OR '1'='1"),
                NOW))
        .containsExactly(alpha, charlie);
    for (List<String> everyKey : java.util.Arrays.asList(null, List.<String>of())) {
      var all = service.configuration(everyKey, NOW);
      assertThat(all)
          .extracting(ConfigurationRuleRevision::ruleKey)
          .isSorted()
          .doesNotHaveDuplicates();
      assertThat(all.stream().filter(r -> r.ruleKey().startsWith("synthetic.filter.")).toList())
          .containsExactly(alpha, bravo, charlie);
    }
  }

  @Test
  void draftRowIsNeverReturned() throws SQLException {
    var key = "synthetic.draft";
    var draftOnly = "synthetic.draft-only";
    register(key);
    register(draftOnly);
    var current = publish(key, 0, FIRST_FROM);
    insertDraft(key, 2, FIRST_FROM);
    insertDraft(draftOnly, 1, FIRST_FROM);

    assertThat(service.effectiveRule(key, NOW)).contains(current);
    assertThat(service.effectiveRule(draftOnly, NOW)).isEmpty();
    assertThat(service.configuration(List.of(key, draftOnly), NOW)).containsExactly(current);
    assertThat(service.configuration(null, NOW))
        .noneMatch(revision -> revision.status() == ConfigurationRuleStatus.DRAFT);
  }

  private static void register(String key) {
    parameters.register(
        new ConfigurationParameter(
            UUID.randomUUID(), key, "synthetic", ParameterValueType.INTEGER, true));
  }

  private static ConfigurationRuleRevision published(String key, Instant from) {
    register(key);
    return publish(key, 0, from);
  }

  private static ConfigurationRuleRevision publish(String key, long expectedVersion, Instant from) {
    return store.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            ACTOR,
            UUID.randomUUID(),
            key,
            expectedVersion,
            new ParameterValue.IntegerValue(expectedVersion + 1),
            from),
        PUBLISHED_AT);
  }

  /** No adapter writes drafts yet, so the row is inserted directly. */
  private static void insertDraft(String key, int version, Instant from) throws SQLException {
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        var s =
            c.prepareStatement(
                "INSERT INTO configuration_revision "
                    + "(id, parameter_id, version, value, effective_from, state, "
                    + "approved_by_ref, approved_at) "
                    + "SELECT ?, id, ?, ?::jsonb, ?::timestamptz, 'DRAFT', ?, now() "
                    + "FROM configuration_parameter WHERE key = ?")) {
      s.setObject(1, UUID.randomUUID());
      s.setInt(2, version);
      s.setString(3, new ParameterValue.IntegerValue(99).toJson());
      s.setString(4, from.toString());
      s.setObject(5, ACTOR);
      s.setString(6, key);
      assertThat(s.executeUpdate()).isEqualTo(1);
    }
  }

  private static List<String> rows(String key) throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      return ConfigDatabase.query(
          s,
          "SELECT to_jsonb(r)::text FROM configuration_revision r "
              + "JOIN configuration_parameter p ON p.id = r.parameter_id WHERE p.key = '"
              + key
              + "' ORDER BY r.version");
    }
  }
}
