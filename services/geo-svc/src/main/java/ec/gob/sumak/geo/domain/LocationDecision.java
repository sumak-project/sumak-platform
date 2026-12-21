package ec.gob.sumak.geo.domain;

import java.util.Optional;
import java.util.function.Function;

/** Outcome of validating one reported location. */
public sealed interface LocationDecision {

  record Validated(Parish parish) implements LocationDecision {}

  record Rejected(RejectionReason reason) implements LocationDecision {}

  /** Accuracy is checked first: an imprecise point cannot prove it is inside or outside. */
  static LocationDecision decide(
      GeoPoint point, double maxAccuracyMeters, Function<GeoPoint, Optional<Parish>> covering) {
    if (point.accuracyMeters() > maxAccuracyMeters) {
      return new Rejected(RejectionReason.INSUFFICIENT_ACCURACY);
    }
    return covering
        .apply(point)
        .<LocationDecision>map(Validated::new)
        .orElseGet(() -> new Rejected(RejectionReason.OUTSIDE_TERRITORY));
  }
}
