package ec.gob.sumak.config.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConfigurationInvariantsTest {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

  @Test
  void parameterAcceptsTheColumnLimits() {
    var parameter =
        new ConfigurationParameter(
            ID, "k".repeat(100), "d".repeat(500), ParameterValueType.INTEGER, false);

    assertThat(parameter.key()).hasSize(100);
    assertThat(parameter.description()).hasSize(500);
  }

  @Test
  void parameterRejectsInvalidText() {
    for (String key : new String[] {null, " ", "k".repeat(101)}) {
      assertThatThrownBy(() -> parameter(key, "synthetic"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("key");
    }
    for (String description : new String[] {null, " ", "d".repeat(501)}) {
      assertThatThrownBy(() -> parameter("synthetic", description))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("description");
    }
  }

  @Test
  void parameterRequiresIdentityAndType() {
    assertThatThrownBy(
            () -> new ConfigurationParameter(null, "k", "d", ParameterValueType.INTEGER, true))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ConfigurationParameter(ID, "k", "d", null, true))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void revisionRejectsBlankKeyAndNonPositiveVersion() {
    assertThatThrownBy(() -> revision(" ", 1, FROM, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> revision(null, 1, FROM, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> revision("k", 0, FROM, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void revisionRequiresValueAndApprover() {
    assertThatThrownBy(
            () ->
                new ConfigurationRuleRevision(
                    ID, "k", 1, null, ConfigurationRuleStatus.PUBLISHED, FROM, null, ID, FROM))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () ->
                new ConfigurationRuleRevision(
                    ID,
                    "k",
                    1,
                    new ParameterValue.IntegerValue(1),
                    ConfigurationRuleStatus.PUBLISHED,
                    FROM,
                    null,
                    null,
                    FROM))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void revisionIntervalMustBeNonEmptyAtMicrosecondPrecision() {
    for (Instant until : new Instant[] {FROM, FROM.minusSeconds(1), FROM.plusNanos(999)}) {
      assertThatThrownBy(() -> revision("k", 1, FROM, until))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("effectiveUntil");
    }
    assertThat(revision("k", 1, FROM, FROM.plusNanos(1_000)).effectiveUntil())
        .isEqualTo(FROM.plusNanos(1_000));
  }

  @Test
  void revisionInstantsAreTruncatedToMicroseconds() {
    var revision = revision("k", 1, FROM.plusNanos(1_999), FROM.plusSeconds(1).plusNanos(999));

    assertThat(revision.effectiveFrom()).isEqualTo(FROM.plusNanos(1_000));
    assertThat(revision.effectiveUntil()).isEqualTo(FROM.plusSeconds(1));
    assertThat(revision.publishedAt()).isEqualTo(FROM);
  }

  @Test
  void supersededAtClosesTheIntervalAndKeepsEverythingElse() {
    var open = revision("k", 3, FROM, null);

    var closed = open.supersededAt(FROM.plusSeconds(60));

    assertThat(closed.status()).isEqualTo(ConfigurationRuleStatus.SUPERSEDED);
    assertThat(closed.effectiveUntil()).isEqualTo(FROM.plusSeconds(60));
    assertThat(closed)
        .usingRecursiveComparison()
        .ignoringFields("status", "effectiveUntil")
        .isEqualTo(open);
    assertThat(open.status()).isEqualTo(ConfigurationRuleStatus.PUBLISHED);
  }

  @Test
  void supersededAtRequiresAStrictlyLaterStart() {
    var open = revision("k", 1, FROM, null);

    for (Instant start : new Instant[] {FROM, FROM.plusNanos(999), FROM.minusSeconds(1)}) {
      assertThatThrownBy(() -> open.supersededAt(start))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> open.supersededAt(null)).isInstanceOf(NullPointerException.class);
  }

  private static ConfigurationParameter parameter(String key, String description) {
    return new ConfigurationParameter(ID, key, description, ParameterValueType.INTEGER, true);
  }

  private static ConfigurationRuleRevision revision(
      String key, long version, Instant from, Instant until) {
    return new ConfigurationRuleRevision(
        ID,
        key,
        version,
        new ParameterValue.IntegerValue(1),
        ConfigurationRuleStatus.PUBLISHED,
        from,
        until,
        ID,
        FROM.plusNanos(999));
  }
}
