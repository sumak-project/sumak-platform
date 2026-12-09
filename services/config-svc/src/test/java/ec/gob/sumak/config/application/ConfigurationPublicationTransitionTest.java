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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Publication as a state transition: what it creates, closes, leaves untouched and rejects. */
class ConfigurationPublicationTransitionTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final String RULE_KEY = "synthetic.rule";

  private final InMemoryConfigurationPublicationStore store =
      new InMemoryConfigurationPublicationStore();
  private final PublishConfigurationRuleService service =
      new PublishConfigurationRuleService(store, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void firstPublicationCreatesAnOpenPublishedRevision() {
    var first = publish(0, NOW);

    assertThat(first.status()).isEqualTo(ConfigurationRuleStatus.PUBLISHED);
    assertThat(first.effectiveUntil()).isNull();
    assertThat(store.history(RULE_KEY)).containsExactly(first);
  }

  @Test
  void laterPublicationsNeverRewriteAnAlreadySupersededRevision() {
    var first = publish(0, NOW);
    var second = publish(1, NOW.plusSeconds(60));
    var closedFirst = store.history(RULE_KEY).getFirst();

    var third = publish(2, NOW.plusSeconds(120));

    assertThat(closedFirst).isEqualTo(first.supersededAt(second.effectiveFrom()));
    assertThat(store.history(RULE_KEY))
        .containsExactly(closedFirst, second.supersededAt(third.effectiveFrom()), third);
  }

  @Test
  void publicationThatDoesNotStartLaterIsRejectedWithoutATransition() {
    var first = publish(0, NOW);

    for (Instant start : new Instant[] {NOW, NOW.minusSeconds(1)}) {
      assertThatThrownBy(() -> publish(1, start)).isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(store.history(RULE_KEY)).containsExactly(first);
    assertThat(store.outboxEvents()).hasSize(1);
  }

  private ConfigurationRuleRevision publish(long expectedVersion, Instant effectiveFrom) {
    return service.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            UUID.fromString("99999999-9999-9999-9999-999999999999"),
            UUID.randomUUID(),
            RULE_KEY,
            expectedVersion,
            new ParameterValue.IntegerValue(expectedVersion),
            effectiveFrom));
  }
}
