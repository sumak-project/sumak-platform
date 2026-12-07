package ec.gob.sumak.citizen.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConsentDecisionTest {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

  private static ConsentDecision decision(String purpose, String policy, String channel) {
    return new ConsentDecision(
        UUID.randomUUID(), UUID.randomUUID(), purpose, policy, true, NOW, channel);
  }

  @Test
  void validDecisionIsCreated() {
    var d = decision("NOTIFICATIONS", "v1.0", "MOBILE");
    assertThat(d.purpose()).isEqualTo("NOTIFICATIONS");
    assertThat(d.granted()).isTrue();
    assertThat(decision("a", "1", "WEB").channel()).isEqualTo("WEB");
  }

  @Test
  void invalidPurposeIsRefused() {
    for (String bad : new String[] {null, "", " ", "a b", "-x", "x".repeat(49), "ñ", "a;b"}) {
      assertThatThrownBy(() -> decision(bad, "v1", "WEB"))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(decision("x".repeat(48), "v1", "WEB")).isNotNull();
  }

  @Test
  void invalidPolicyVersionIsRefused() {
    for (String bad : new String[] {null, "", "v 1", "_v", "v".repeat(33)}) {
      assertThatThrownBy(() -> decision("p", bad, "WEB"))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(decision("p", "v".repeat(32), "WEB")).isNotNull();
  }

  @Test
  void invalidChannelIsRefused() {
    for (String bad : new String[] {null, "", "SMS", "web"}) {
      assertThatThrownBy(() -> decision("p", "v1", bad))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void requiredReferencesAreNotNull() {
    assertThatThrownBy(
            () -> new ConsentDecision(null, UUID.randomUUID(), "p", "v1", true, NOW, "WEB"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new ConsentDecision(UUID.randomUUID(), null, "p", "v1", true, NOW, "WEB"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () ->
                new ConsentDecision(
                    UUID.randomUUID(), UUID.randomUUID(), "p", "v1", true, null, "WEB"))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void sameOutcomeNeedsSamePolicyVersionAndSameDecision() {
    var d = decision("p", "v1", "WEB");
    assertThat(d.sameOutcomeAs("v1", true)).isTrue();
    assertThat(d.sameOutcomeAs("v1", false)).isFalse();
    assertThat(d.sameOutcomeAs("v2", true)).isFalse();
  }
}
