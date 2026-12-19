package ec.gob.sumak.geo.domain;

/** WGS 84 point with its GPS accuracy. Restricted personal data: never printed. */
public record GeoPoint(double latitude, double longitude, double accuracyMeters) {
  public GeoPoint {
    if (!(latitude >= -90 && latitude <= 90)
        || !(longitude >= -180 && longitude <= 180)
        || !(accuracyMeters >= 0)) {
      throw new IllegalArgumentException("point out of range");
    }
  }

  @Override
  public String toString() {
    return "GeoPoint[redacted]";
  }
}
