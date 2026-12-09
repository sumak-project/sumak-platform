package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.adapter.out.InMemoryConfigurationPublicationStore;
import ec.gob.sumak.config.domain.ParameterValue;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Synthetic ages with no policy meaning. */
class AgeThresholdQueryServiceTest {
  private static final Instant FIRST_FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant SECOND_FROM = Instant.parse("2026-07-01T12:00:00Z");
  private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");
  private static final List<String> MEMBERS = List.of("registrationAge", "voteAge", "incidentAge");

  private final InMemoryConfigurationPublicationStore store =
      new InMemoryConfigurationPublicationStore();

  @Test
  void returnsEachThresholdIndependentlyWithTheRuleVersion() {
    publish(0, FIRST_FROM, ages(41, 57, 73));

    assertThat(service(NOW).ageThresholds(NOW)).isEqualTo(new AgeThresholds(41, 57, 73, 1));
  }

  @Test
  void asOfSelectsTheRevisionInForce() {
    publish(0, FIRST_FROM, ages(41, 57, 73));
    publish(1, SECOND_FROM, ages(97, 13, 29));
    var service = service(NOW);

    assertThat(service.ageThresholds(SECOND_FROM.minus(1, ChronoUnit.MICROS)))
        .isEqualTo(new AgeThresholds(41, 57, 73, 1));
    assertThat(service.ageThresholds(SECOND_FROM)).isEqualTo(new AgeThresholds(97, 13, 29, 2));
  }

  @Test
  void nullAsOfUsesTheClockInstant() {
    publish(0, FIRST_FROM, ages(41, 57, 73));
    publish(1, SECOND_FROM, ages(97, 13, 29));

    assertThat(service(SECOND_FROM.minusNanos(1)).ageThresholds(null).ruleVersion()).isEqualTo(1);
    assertThat(service(SECOND_FROM).ageThresholds(null).ruleVersion()).isEqualTo(2);
    assertThatThrownBy(() -> service(FIRST_FROM.minusNanos(1)).ageThresholds(null))
        .isInstanceOf(AgeThresholdsUnavailableException.class)
        .hasMessageContaining(FIRST_FROM.minusNanos(1).toString());
  }

  @Test
  void nothingInForceIsUnavailableInsteadOfDefaulted() {
    var service = service(NOW);

    assertThatThrownBy(() -> service.ageThresholds(NOW))
        .isInstanceOf(AgeThresholdsUnavailableException.class)
        .hasMessageContaining(NOW.toString());

    publish(0, SECOND_FROM, ages(41, 57, 73));

    assertThatThrownBy(() -> service.ageThresholds(NOW))
        .isInstanceOf(AgeThresholdsUnavailableException.class);
  }

  @Test
  void anotherRuleIsNeverUsedAsAFallback() {
    publish("synthetic.other", 0, FIRST_FROM, ages(41, 57, 73));

    assertThatThrownBy(() -> service(NOW).ageThresholds(NOW))
        .isInstanceOf(AgeThresholdsUnavailableException.class);
  }

  @Test
  void zeroAndTheLargestIntAreAccepted() {
    publish(0, FIRST_FROM, ages(0, Integer.MAX_VALUE, 0));
    publish(1, SECOND_FROM, ages(Integer.MAX_VALUE, 0, Integer.MAX_VALUE));
    var service = service(NOW);

    assertThat(service.ageThresholds(FIRST_FROM))
        .isEqualTo(new AgeThresholds(0, Integer.MAX_VALUE, 0, 1));
    assertThat(service.ageThresholds(SECOND_FROM))
        .isEqualTo(new AgeThresholds(Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 2));
  }

  @Test
  void anyThresholdOutOfRangeIsInvalid() {
    long version = 0;
    for (String member : MEMBERS) {
      for (long invalid :
          new long[] {
            -1, Long.MIN_VALUE, Integer.MAX_VALUE + 1L, (1L << 32) + 41, Long.MAX_VALUE
          }) {
        var values = ages(41, 57, 73);
        values.put(member, invalid);
        assertInvalid(version++, new ParameterValue.IntegerSetValue(values), member);
      }
    }
  }

  @Test
  void anyMissingThresholdIsInvalidAndNothingPartialIsReturned() {
    long version = 0;
    for (String member : MEMBERS) {
      var values = ages(41, 57, 73);
      values.remove(member);
      assertInvalid(version++, new ParameterValue.IntegerSetValue(values), member);
    }
  }

  @Test
  void memberNamesAreCaseSensitive() {
    var values = ages(41, 57, 73);
    values.put("voteage", values.remove("voteAge"));

    assertInvalid(0, new ParameterValue.IntegerSetValue(values), "voteAge");
  }

  @Test
  void valueThatIsNotAnIntegerSetIsInvalid() {
    long version = 0;
    for (ParameterValue wrong :
        List.of(
            new ParameterValue.IntegerValue(41),
            new ParameterValue.DecimalValue(new BigDecimal("41.5")),
            new ParameterValue.BooleanValue(true),
            new ParameterValue.TextValue("{\"voteAge\":57}"))) {
      assertInvalid(version++, wrong, "not an integer set");
    }
  }

  @Test
  void invalidRevisionInForceDoesNotFallBackToAnOlderValidOne() {
    publish(0, FIRST_FROM, ages(41, 57, 73));
    publish(1, SECOND_FROM, Map.of("voteAge", 57L));

    assertThatThrownBy(() -> service(NOW).ageThresholds(SECOND_FROM))
        .isInstanceOf(InvalidAgeThresholdsException.class)
        .hasMessageContaining("version 2");
  }

  @Test
  void surveyThresholdIsNotExposed() {
    long version = 0;
    for (long survey : new long[] {89, -1, Long.MAX_VALUE}) {
      var values = ages(41, 57, 73);
      values.put("surveyAge", survey);
      var from = FIRST_FROM.plusSeconds(version);
      publish(version++, from, values);

      assertThat(service(NOW).ageThresholds(from))
          .isEqualTo(new AgeThresholds(41, 57, 73, version));
    }
    assertThat(AgeThresholds.class.getRecordComponents())
        .extracting(RecordComponent::getName)
        .containsExactly("registrationAge", "voteAge", "incidentAge", "ruleVersion");
  }

  @Test
  void resultRejectsNegativeAgesAndNonPositiveVersions() {
    for (int[] ages : new int[][] {{-1, 0, 0}, {0, -1, 0}, {0, 0, -1}}) {
      assertThatThrownBy(() -> new AgeThresholds(ages[0], ages[1], ages[2], 1))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("ages");
    }
    assertThatThrownBy(() -> new AgeThresholds(0, 0, 0, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ruleVersion");
  }

  /** Publishes {@code value} as the successor of {@code expectedVersion} and reads it. */
  private void assertInvalid(long expectedVersion, ParameterValue value, String reason) {
    var from = FIRST_FROM.plusSeconds(expectedVersion);
    publish(AgeThresholdQueryService.RULE_CODE, expectedVersion, from, value);

    assertThatThrownBy(() -> service(NOW).ageThresholds(from))
        .isInstanceOf(InvalidAgeThresholdsException.class)
        .hasMessageContaining("version " + (expectedVersion + 1))
        .hasMessageContaining(reason);
  }

  private static Map<String, Long> ages(long registration, long vote, long incident) {
    return new HashMap<>(
        Map.of("registrationAge", registration, "voteAge", vote, "incidentAge", incident));
  }

  private AgeThresholdQueryService service(Instant now) {
    var clock = Clock.fixed(now, ZoneOffset.UTC);
    return new AgeThresholdQueryService(new ConfigurationQueryService(store, clock), clock);
  }

  private void publish(long expectedVersion, Instant from, Map<String, Long> values) {
    publish(AgeThresholdQueryService.RULE_CODE, expectedVersion, from, values);
  }

  private void publish(String key, long expectedVersion, Instant from, Map<String, Long> values) {
    publish(key, expectedVersion, from, new ParameterValue.IntegerSetValue(values));
  }

  private void publish(String key, long expectedVersion, Instant from, ParameterValue value) {
    store.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(), ACTOR, UUID.randomUUID(), key, expectedVersion, value, from),
        FIRST_FROM.minusSeconds(3600));
  }
}
