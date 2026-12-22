package ec.gob.sumak.incident.domain;

/** WGS 84 point. Restricted personal data: never log or trace it. */
public record GeoPoint(double latitude, double longitude, double accuracyMeters) {
  private static final double MAX_ACCURACY = 999_999.99;

  public GeoPoint {
    requireRange(latitude, -90, 90, "latitude");
    requireRange(longitude, -180, 180, "longitude");
    requireRange(accuracyMeters, 0, MAX_ACCURACY, "accuracy");
  }

  private static void requireRange(double value, double min, double max, String field) {
    // Written so that NaN fails; the value itself is never part of the message.
    if (!(value >= min && value <= max)) {
      throw new IllegalArgumentException(field + " is out of range");
    }
  }

  @Override
  public String toString() {
    return "GeoPoint[redacted]";
  }
}
