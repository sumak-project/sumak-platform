package ec.gob.sumak.config.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * State transitions of a revision in the documented lifecycle {@code DRAFT} to {@code PUBLISHED} to
 * {@code SUPERSEDED} (CFG data dictionary). The domain has no operation that publishes a draft; its
 * only transition is {@code PUBLISHED} to {@code SUPERSEDED}.
 */
class ConfigurationRuleLifecycleTest {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant NEXT = FROM.plusSeconds(60);
  private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

  @Test
  void publishedRevisionBecomesSupersededAndTheSourceIsUnchanged() {
    var published = revision(ConfigurationRuleStatus.PUBLISHED, null);

    var superseded = published.supersededAt(NEXT);

    assertThat(superseded.status()).isEqualTo(ConfigurationRuleStatus.SUPERSEDED);
    assertThat(superseded.effectiveUntil()).isEqualTo(NEXT);
    assertThat(published.status()).isEqualTo(ConfigurationRuleStatus.PUBLISHED);
    assertThat(published.effectiveUntil()).isNull();
  }

  @ParameterizedTest
  @EnumSource(names = {"DRAFT", "SUPERSEDED"})
  void onlyAPublishedRevisionCanBeSuperseded(ConfigurationRuleStatus status) {
    var revision = revision(status, status == ConfigurationRuleStatus.SUPERSEDED ? NEXT : null);

    assertThatThrownBy(() -> revision.supersededAt(NEXT.plusSeconds(60)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(status.name());
  }

  @Test
  void supersededRevisionCannotBeClosedAgainSoItsIntervalIsNeverRewritten() {
    var superseded = revision(ConfigurationRuleStatus.PUBLISHED, null).supersededAt(NEXT);

    assertThatThrownBy(() -> superseded.supersededAt(NEXT.plusSeconds(60)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(superseded.effectiveUntil()).isEqualTo(NEXT);
  }

  @Test
  void supersededRevisionAndItsSuccessorStartDoNotOverlap() {
    var superseded = revision(ConfigurationRuleStatus.PUBLISHED, null).supersededAt(NEXT);

    assertThat(superseded.isEffectiveAt(NEXT.minusNanos(1_000))).isTrue();
    assertThat(superseded.isEffectiveAt(NEXT)).isFalse();
  }

  private static ConfigurationRuleRevision revision(ConfigurationRuleStatus status, Instant until) {
    return new ConfigurationRuleRevision(
        ID, "synthetic.rule", 1, new ParameterValue.IntegerValue(1), status, FROM, until, ID, FROM);
  }
}
