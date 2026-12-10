package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.adapter.out.InMemoryConfigurationPublicationStore;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConfigurationQueryServiceTest {
  private static final Instant FIRST_FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant SECOND_FROM = Instant.parse("2026-07-01T12:00:00Z");
  private static final Instant NOW = Instant.parse("2026-06-15T12:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");
  private static final String KEY = "synthetic.query";

  private final InMemoryConfigurationPublicationStore store =
      new InMemoryConfigurationPublicationStore();

  @Test
  void firstRevisionAppliesExactlyFromItsStart() {
    var first = publish(KEY, 0, FIRST_FROM);
    var service = service(NOW);

    for (Instant before :
        List.of(
            FIRST_FROM.minusSeconds(1),
            FIRST_FROM.minus(1, ChronoUnit.MICROS),
            FIRST_FROM.minusNanos(1))) {
      assertThat(service.effectiveRule(KEY, before)).as(before.toString()).isEmpty();
      assertThat(service.configuration(List.of(KEY), before)).as(before.toString()).isEmpty();
    }
    assertThat(service.effectiveRule(KEY, FIRST_FROM)).contains(first);
    assertThat(service.configuration(List.of(KEY), FIRST_FROM)).containsExactly(first);
  }

  @Test
  void successorTakesOverExactlyAtItsStartAndThePastStaysReadable() {
    var first = publish(KEY, 0, FIRST_FROM);
    var second = publish(KEY, 1, SECOND_FROM);
    var superseded = first.supersededAt(SECOND_FROM);
    var service = service(NOW);

    for (Instant instant :
        List.of(
            FIRST_FROM, NOW, SECOND_FROM.minus(1, ChronoUnit.MICROS), SECOND_FROM.minusNanos(1))) {
      assertThat(service.effectiveRule(KEY, instant)).as(instant.toString()).contains(superseded);
      assertThat(service.configuration(List.of(KEY), instant)).containsExactly(superseded);
    }
    for (Instant instant :
        List.of(SECOND_FROM, SECOND_FROM.plusNanos(1), SECOND_FROM.plusSeconds(1))) {
      assertThat(service.effectiveRule(KEY, instant)).as(instant.toString()).contains(second);
      assertThat(service.configuration(List.of(KEY), instant)).containsExactly(second);
    }
  }

  @Test
  void futurePublicationIsNotReturnedBeforeItsStart() {
    var current = publish(KEY, 0, FIRST_FROM);
    var future = publish(KEY, 1, SECOND_FROM);
    publish("synthetic.query.future-only", 0, SECOND_FROM);
    var service = service(NOW);

    assertThat(service.configuration(null, null))
        .containsExactly(current.supersededAt(future.effectiveFrom()));
  }

  @Test
  void nullAsOfReadsTheClockInstant() {
    publish(KEY, 0, FIRST_FROM);
    var second = publish(KEY, 1, SECOND_FROM);

    assertThat(service(FIRST_FROM.minusNanos(1)).configuration(List.of(KEY), null)).isEmpty();
    assertThat(service(SECOND_FROM.minusNanos(1)).configuration(List.of(KEY), null))
        .extracting(ConfigurationRuleRevision::version)
        .containsExactly(1L);
    assertThat(service(SECOND_FROM).configuration(List.of(KEY), null)).containsExactly(second);
  }

  @Test
  void nullOrEmptyKeysReadEveryKeyOrderedByKey() {
    var charlie = publish("synthetic.c", 0, FIRST_FROM);
    var alpha = publish("synthetic.a", 0, FIRST_FROM);
    var bravo = publish("synthetic.b", 0, FIRST_FROM);
    var service = service(NOW);

    assertThat(service.configuration(null, NOW)).containsExactly(alpha, bravo, charlie);
    assertThat(service.configuration(List.of(), NOW)).containsExactly(alpha, bravo, charlie);
    assertThat(service.configuration(List.of("synthetic.c", "synthetic.a", "synthetic.c"), NOW))
        .containsExactly(alpha, charlie);
  }

  @Test
  void unknownKeysAreOmitted() {
    var known = publish(KEY, 0, FIRST_FROM);
    var service = service(NOW);

    assertThat(service.configuration(List.of("synthetic.unknown", KEY), NOW))
        .containsExactly(known);
    assertThat(service.configuration(List.of("synthetic.unknown"), NOW)).isEmpty();
    assertThat(service.effectiveRule("synthetic.unknown", NOW)).isEmpty();
  }

  @Test
  void invalidInputsAreRejected() {
    var service = service(NOW);
    var longest = "k".repeat(100);

    for (String invalid : Arrays.asList(null, "", "   ", longest + "k")) {
      assertThatThrownBy(() -> service.configuration(Arrays.asList(KEY, invalid), NOW))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageStartingWith("key ");
      assertThatThrownBy(() -> service.effectiveRule(invalid, NOW))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageStartingWith("ruleCode ");
    }
    assertThatThrownBy(() -> service.effectiveRule(KEY, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("asOf");

    var published = publish(longest, 0, FIRST_FROM);
    assertThat(service.effectiveRule(longest, NOW)).contains(published);
    assertThat(service.configuration(List.of(longest), NOW)).containsExactly(published);
  }

  @Test
  void draftRevisionIsNeverEffective() {
    var draft =
        new ConfigurationRuleRevision(
            UUID.randomUUID(),
            KEY,
            1,
            new ParameterValue.IntegerValue(1),
            ConfigurationRuleStatus.DRAFT,
            FIRST_FROM,
            null,
            ACTOR,
            FIRST_FROM);

    assertThat(draft.isEffectiveAt(FIRST_FROM)).isFalse();
    assertThat(draft.isEffectiveAt(NOW)).isFalse();
  }

  @Test
  void queriesDoNotModifyHistory() {
    publish(KEY, 0, FIRST_FROM);
    publish(KEY, 1, SECOND_FROM);
    var history = store.history(KEY);
    var events = store.outboxEvents();
    var service = service(NOW);

    for (Instant instant : List.of(FIRST_FROM.minusSeconds(1), NOW, SECOND_FROM)) {
      service.configuration(null, instant);
      service.configuration(List.of(KEY), null);
      service.effectiveRule(KEY, instant);
    }

    assertThat(store.history(KEY)).isEqualTo(history);
    assertThat(store.outboxEvents()).isEqualTo(events);
  }

  private ConfigurationQueryService service(Instant now) {
    return new ConfigurationQueryService(store, Clock.fixed(now, ZoneOffset.UTC));
  }

  private ConfigurationRuleRevision publish(String key, long expectedVersion, Instant from) {
    return store.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            ACTOR,
            UUID.randomUUID(),
            key,
            expectedVersion,
            new ParameterValue.IntegerValue(expectedVersion + 1),
            from),
        FIRST_FROM.minusSeconds(3600));
  }
}
