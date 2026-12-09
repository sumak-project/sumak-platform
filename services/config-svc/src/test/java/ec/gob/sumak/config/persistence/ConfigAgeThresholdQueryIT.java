package ec.gob.sumak.config.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationParameterRepository;
import ec.gob.sumak.config.adapter.out.PostgresConfigurationPublicationStore;
import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.AgeThresholds;
import ec.gob.sumak.config.application.AgeThresholdsUnavailableException;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: age thresholds against PostgreSQL, run as the runtime role. Synthetic data
 * only; the ages have no policy meaning.
 */
@Testcontainers
class ConfigAgeThresholdQueryIT {

  private static final Instant FIRST_FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant SECOND_FROM = Instant.parse("2026-07-01T12:00:00.000005Z");
  private static final Instant PUBLISHED_AT = Instant.parse("2026-05-01T08:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");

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
  void storedIntegerSetRoundTripsAndSwitchesAtTheEffectiveDate() {
    var service = service(SECOND_FROM.minus(1, ChronoUnit.MICROS));
    assertUnavailable(service, null);

    parameters.register(
        new ConfigurationParameter(
            UUID.randomUUID(),
            AgeThresholdQueryService.RULE_CODE,
            "synthetic",
            ParameterValueType.INTEGER_SET,
            true));
    assertUnavailable(service, null);

    publish(0, FIRST_FROM, 0, 57, Integer.MAX_VALUE);
    publish(1, SECOND_FROM, 97, 13, 29);
    var first = new AgeThresholds(0, 57, Integer.MAX_VALUE, 1);
    var second = new AgeThresholds(97, 13, 29, 2);

    assertUnavailable(service, FIRST_FROM.minus(1, ChronoUnit.MICROS));
    assertThat(service.ageThresholds(FIRST_FROM)).isEqualTo(first);
    assertThat(service.ageThresholds(SECOND_FROM.minusNanos(1))).isEqualTo(first);
    assertThat(service.ageThresholds(null)).isEqualTo(first);
    assertThat(service.ageThresholds(SECOND_FROM)).isEqualTo(second);
    assertThat(service(SECOND_FROM).ageThresholds(null)).isEqualTo(second);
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
      // Before every published revision, so the result does not depend on test order.
      assertUnavailable(
          application.getBean(AgeThresholdQueryService.class), FIRST_FROM.minusSeconds(1));
    }
  }

  private static void assertUnavailable(AgeThresholdQueryService service, Instant asOf) {
    assertThatThrownBy(() -> service.ageThresholds(asOf))
        .isInstanceOf(AgeThresholdsUnavailableException.class);
  }

  private static AgeThresholdQueryService service(Instant now) {
    var clock = Clock.fixed(now, ZoneOffset.UTC);
    return new AgeThresholdQueryService(new ConfigurationQueryService(store, clock), clock);
  }

  private static void publish(
      long expectedVersion, Instant from, long registration, long vote, long incident) {
    store.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            ACTOR,
            UUID.randomUUID(),
            AgeThresholdQueryService.RULE_CODE,
            expectedVersion,
            new ParameterValue.IntegerSetValue(
                Map.of("registrationAge", registration, "voteAge", vote, "incidentAge", incident)),
            from),
        PUBLISHED_AT);
  }
}
