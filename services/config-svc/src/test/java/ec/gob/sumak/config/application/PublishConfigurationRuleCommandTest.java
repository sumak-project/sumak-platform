package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.domain.ParameterValue;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublishConfigurationRuleCommandTest {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final UUID COMMAND = UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID ACTOR = UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final ParameterValue VALUE = new ParameterValue.IntegerValue(30);

  @Test
  void digestIsTheSha256OfTheLengthPrefixedRequest() {
    // sha256 of "1:k1:07:INTEGER2:3020:2026-06-01T12:00:00Z"
    assertThat(command("k", 0, VALUE, FROM).requestDigest())
        .isEqualTo("17a46040d2f8ca2d09c682f273c2614b9290f4c73fcabed4d3fb76b3d1e4fc6e");
  }

  @Test
  void digestIgnoresCommandActorAndRevisionIdentifiers() {
    var first = command("k", 0, VALUE, FROM);
    var retry =
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "k", 0, VALUE, FROM);

    assertThat(retry.requestDigest()).isEqualTo(first.requestDigest());
  }

  @Test
  void digestCoversEveryRequestedChange() {
    var digests =
        List.of(
                command("k", 0, VALUE, FROM),
                command("other", 0, VALUE, FROM),
                command("k", 1, VALUE, FROM),
                command("k", 0, new ParameterValue.IntegerValue(31), FROM),
                command("k", 0, new ParameterValue.DecimalValue(new BigDecimal("30")), FROM),
                command("k", 0, new ParameterValue.TextValue("30"), FROM),
                command("k", 0, VALUE, FROM.plusNanos(1_000)))
            .stream()
            .map(PublishConfigurationRuleCommand::requestDigest)
            .toList();

    assertThat(digests).doesNotHaveDuplicates().allMatch(d -> d.matches("[0-9a-f]{64}"));
  }

  @Test
  void digestUsesTheCanonicalValueAndStoredPrecision() {
    var first =
        command(
            "k",
            0,
            new ParameterValue.DecimalValue(new BigDecimal("10.50")),
            FROM.plusNanos(1_001));
    var equivalent =
        command(
            "k", 0, new ParameterValue.DecimalValue(new BigDecimal("10.5")), FROM.plusNanos(1_999));

    assertThat(equivalent.requestDigest()).isEqualTo(first.requestDigest());
    assertThat(first.effectiveFrom()).isEqualTo(FROM.plusNanos(1_000));
    assertThat(
            command("k", 0, new ParameterValue.IntegerSetValue(Map.of("a", 1L, "b", 2L)), FROM)
                .requestDigest())
        .isEqualTo(
            command("k", 0, new ParameterValue.IntegerSetValue(Map.of("b", 2L, "a", 1L)), FROM)
                .requestDigest());
  }

  @Test
  void scopeIsTheActingAccount() {
    assertThat(command("k", 0, VALUE, FROM).scopeKey()).isEqualTo("actor:" + ACTOR);
  }

  @Test
  void invalidInputIsRejected() {
    assertThatThrownBy(() -> command(" ", 0, VALUE, FROM))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command("k", -1, VALUE, FROM))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command("k", 0, null, FROM)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> command("k", 0, VALUE, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () ->
                new PublishConfigurationRuleCommand(
                    COMMAND, null, UUID.randomUUID(), "k", 0, VALUE, FROM))
        .isInstanceOf(NullPointerException.class);
  }

  private static PublishConfigurationRuleCommand command(
      String key, long expectedVersion, ParameterValue value, Instant effectiveFrom) {
    return new PublishConfigurationRuleCommand(
        COMMAND, ACTOR, UUID.randomUUID(), key, expectedVersion, value, effectiveFrom);
  }
}
