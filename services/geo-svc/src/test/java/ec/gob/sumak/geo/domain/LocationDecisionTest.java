package ec.gob.sumak.geo.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LocationDecisionTest {
  private final Parish parish = new Parish(UUID.randomUUID(), "SYN-PARISH-01", "Synthetic", 1);

  @Test
  void coveredPointIsValidated() {
    var decision =
        LocationDecision.decide(new GeoPoint(0, 0, 100), 100, point -> Optional.of(parish));

    assertThat(decision).isEqualTo(new LocationDecision.Validated(parish));
  }

  @Test
  void uncoveredPointIsOutsideTheTerritory() {
    var decision = LocationDecision.decide(new GeoPoint(0, 0, 5), 100, point -> Optional.empty());

    assertThat(decision)
        .isEqualTo(new LocationDecision.Rejected(RejectionReason.OUTSIDE_TERRITORY));
  }

  @Test
  void impreciseFixIsRejectedWithoutASpatialQuery() {
    var decision =
        LocationDecision.decide(
            new GeoPoint(0, 0, 100.1),
            100,
            point -> {
              throw new AssertionError("no query expected");
            });

    assertThat(decision)
        .isEqualTo(new LocationDecision.Rejected(RejectionReason.INSUFFICIENT_ACCURACY));
  }

  @Test
  void invalidPointsAreRefusedAndValidOnesAreNeverPrinted() {
    assertThatThrownBy(() -> new GeoPoint(91, 0, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeoPoint(0, 181, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeoPoint(0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeoPoint(Double.NaN, 0, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new GeoPoint(12.5, -40.5, 3).toString()).isEqualTo("GeoPoint[redacted]");
  }
}
