package ec.gob.sumak.config.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.application.AgeBounds;
import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.AgeThresholdUpdateRejectedException;
import ec.gob.sumak.config.application.AgeThresholdUpdateRejectedException.Reason;
import ec.gob.sumak.config.application.AgeThresholds;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.PublishConfigurationRuleService;
import ec.gob.sumak.config.application.UpdateAgeThresholdsCommand;
import ec.gob.sumak.config.application.UpdateAgeThresholdsService;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
 * Integration gate: age threshold updates against PostgreSQL, run as the runtime role. Synthetic
 * data only; the ages and bounds have no policy meaning.
 */
@Testcontainers
class ConfigAgeThresholdUpdateIT {

  private static final Instant NOW = Instant.parse("2026-05-01T08:00:00Z");
  private static final Instant FIRST_FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant SECOND_FROM = Instant.parse("2026-07-01T12:00:00Z");
  private static final UUID ACTOR = new UUID(0, 1);
  private static final UUID OTHER_ACTOR = new UUID(0, 2);

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static PostgresConfigurationParameterRepository parameters;
  private static PostgresConfigurationPublicationStore store;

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
  }

  @Test
  void updatesKeepOmittedAgesRecordTheChangeAndStayIdempotent() throws Exception {
    var service = service(NOW, new AgeBounds(1, 120));
    var first = command(ACTOR, 16, 18, 14, FIRST_FROM, 0);

    assertRejected(() -> service(NOW, null).update(first), Reason.BOUNDS_NOT_CONFIGURED);
    assertThat(parameters.findByKey(AgeThresholdQueryService.RULE_CODE)).isEmpty();

    var published = service.update(first);
    var second = command(OTHER_ACTOR, null, 17, null, SECOND_FROM, 1);
    var changed = service.update(second);

    assertThat(published.version()).isEqualTo(1);
    assertThat(changed.version()).isEqualTo(2);
    // A retry returns the first result, even after its effective date and later versions.
    var later = service(SECOND_FROM.plusSeconds(60), new AgeBounds(1, 120));
    assertThat(later.update(first)).isEqualTo(published);
    assertThat(later.update(second)).isEqualTo(changed);
    assertThatThrownBy(
            () ->
                later.update(
                    new UpdateAgeThresholdsCommand(
                        second.commandId(), OTHER_ACTOR, null, 19, null, SECOND_FROM, 1)))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThatThrownBy(
            () -> service.update(command(ACTOR, null, 20, null, SECOND_FROM.plusSeconds(1), 1)))
        .isInstanceOf(StaleConfigurationVersionException.class);
    assertThatThrownBy(
            () -> service.update(command(ACTOR, null, 20, null, SECOND_FROM.plusSeconds(1), 9)))
        .isInstanceOf(StaleConfigurationVersionException.class);
    assertRejected(
        () -> service.update(command(ACTOR, null, 121, null, SECOND_FROM.plusSeconds(1), 2)),
        Reason.AGE_OUT_OF_BOUNDS);
    assertRejected(
        () -> service.update(command(ACTOR, null, 20, null, NOW.minusSeconds(1), 2)),
        Reason.EFFECTIVE_FROM_IN_PAST);
    // The new start must follow the one it replaces.
    assertThatThrownBy(() -> service.update(command(ACTOR, null, 20, null, SECOND_FROM, 2)))
        .isInstanceOf(IllegalArgumentException.class);

    var history = store.history(AgeThresholdQueryService.RULE_CODE);
    assertThat(history).extracting(ConfigurationRuleRevision::version).containsExactly(1L, 2L);
    assertThat(history)
        .extracting(revision -> revision.value().toJson())
        .containsExactly(
            "{\"incidentAge\":14,\"registrationAge\":16,\"voteAge\":18}",
            "{\"incidentAge\":14,\"registrationAge\":16,\"voteAge\":17}");
    assertThat(history)
        .extracting(ConfigurationRuleRevision::approvedByRef)
        .containsExactly(ACTOR, OTHER_ACTOR);
    assertThat(history)
        .extracting(ConfigurationRuleRevision::publishedAt)
        .containsExactly(NOW, NOW);
    assertThat(history.getFirst().value()).isEqualTo(published.value());
    assertThat(history.getFirst().effectiveUntil()).isEqualTo(SECOND_FROM);

    var queries =
        new AgeThresholdQueryService(
            new ConfigurationQueryService(store, Clock.systemUTC()), Clock.systemUTC());
    assertThat(queries.ageThresholds(SECOND_FROM.minusNanos(1)))
        .isEqualTo(new AgeThresholds(16, 18, 14, 1));
    assertThat(queries.ageThresholds(SECOND_FROM)).isEqualTo(new AgeThresholds(16, 17, 14, 2));

    try (var connection = ConfigDatabase.asRuntime(POSTGRES);
        var statement = connection.createStatement()) {
      assertThat(
              ConfigDatabase.query(
                  statement,
                  "SELECT event_type || ':' || aggregate_version || ':' || state"
                      + " FROM outbox_event ORDER BY aggregate_version"))
          .isEqualTo(
              List.of(
                  "ConfigurationRulePublished:1:PENDING", "ConfigurationRulePublished:2:PENDING"));
      assertThat(ConfigDatabase.query(statement, "SELECT count(*) FROM idempotency_record"))
          .containsExactly("2");
    }
  }

  @Test
  void boundsComeFromConfiguration() {
    try (var application = start("--CONFIG_AGE_DEMO_MIN=1", "--CONFIG_AGE_DEMO_MAX=120")) {
      assertRejected(
          () ->
              application
                  .getBean(UpdateAgeThresholdsService.class)
                  .update(command(ACTOR, 121, 121, 121, Instant.now().plusSeconds(3600), 0)),
          Reason.AGE_OUT_OF_BOUNDS);
    }
    assertThatThrownBy(() -> start("--CONFIG_AGE_DEMO_MIN=1"))
        .hasStackTraceContaining("configure both age bounds or neither");
  }

  private static org.springframework.context.ConfigurableApplicationContext start(
      String... bounds) {
    var arguments =
        new java.util.ArrayList<>(
            List.of(
                "--server.port=0",
                "--CONFIG_GRPC_ENABLED=false",
                "--CONFIG_DB_URL=" + ConfigDatabase.url(POSTGRES),
                "--CONFIG_DB_USERNAME=" + ConfigDatabase.RUNTIME_USER,
                "--CONFIG_DB_PASSWORD=" + ConfigDatabase.RUNTIME_PASSWORD));
    arguments.addAll(List.of(bounds));
    return new SpringApplicationBuilder(ConfigServiceApplication.class)
        .run(arguments.toArray(String[]::new));
  }

  private static void assertRejected(Runnable call, Reason reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            AgeThresholdUpdateRejectedException.class,
            rejected -> assertThat(rejected.reason()).isEqualTo(reason));
  }

  private static UpdateAgeThresholdsService service(Instant now, AgeBounds bounds) {
    var clock = Clock.fixed(now, ZoneOffset.UTC);
    return new UpdateAgeThresholdsService(
        parameters, store, new PublishConfigurationRuleService(store, clock), bounds, clock);
  }

  private static UpdateAgeThresholdsCommand command(
      UUID actor,
      Integer registration,
      Integer vote,
      Integer incident,
      Instant from,
      long version) {
    return new UpdateAgeThresholdsCommand(
        UUID.randomUUID(), actor, registration, vote, incident, from, version);
  }
}
