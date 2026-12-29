package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistryValidationTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private final UUID key = UUID.randomUUID();
  private final UUID rule = UUID.randomUUID();
  private final UUID registry = UUID.randomUUID();

  @Test
  void allowNeedsARegistryRecordAndALaterExpiry() {
    var allowed =
        RegistryValidation.allow(
            UUID.randomUUID(),
            registry,
            key,
            Purpose.VOTE,
            rule,
            "proof-1",
            NOW,
            NOW.plusSeconds(60));
    assertThat(allowed.decision()).isEqualTo(EligibilityDecision.ALLOW);
    assertThat(allowed.expiresAt()).contains(NOW.plusSeconds(60));
    assertThatThrownBy(
            () ->
                RegistryValidation.allow(
                    UUID.randomUUID(), registry, key, Purpose.VOTE, rule, "p", NOW, NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(
            () ->
                RegistryValidation.allow(
                    UUID.randomUUID(), null, key, Purpose.VOTE, rule, "p", NOW, NOW.plusSeconds(1)))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void denyAndPendingNeverExpireAndMayHaveNoRecord() {
    var denied =
        RegistryValidation.deny(UUID.randomUUID(), null, key, Purpose.INCIDENT, rule, null, NOW);
    assertThat(denied.decision()).isEqualTo(EligibilityDecision.DENY);
    assertThat(denied.expiresAt()).isEmpty();
    assertThat(denied.registryId()).isEmpty();
    var pending =
        RegistryValidation.pending(UUID.randomUUID(), key, Purpose.REGISTRATION, rule, null, NOW);
    assertThat(pending.decision()).isEqualTo(EligibilityDecision.PENDING);
  }

  @Test
  void proofRefIsBoundedAndNotBlank() {
    assertThatThrownBy(
            () ->
                RegistryValidation.deny(
                    UUID.randomUUID(), null, key, Purpose.VOTE, rule, "x".repeat(161), NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(
            () ->
                RegistryValidation.deny(UUID.randomUUID(), null, key, Purpose.VOTE, rule, " ", NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
  }
}
