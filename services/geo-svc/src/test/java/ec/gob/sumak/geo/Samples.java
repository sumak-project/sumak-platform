package ec.gob.sumak.geo;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Synthetic IncidentReported payloads. The digits of the point are searched for in leaks. */
public final class Samples {
  public static final String LATITUDE = "0.0512345";
  public static final String LONGITUDE = "-78.2854321";
  public static final String ACCURACY = "7.25";

  private Samples() {}

  public static byte[] incidentReported(UUID eventId, UUID incidentRef) {
    return incidentReported(eventId, incidentRef, LATITUDE, LONGITUDE, ACCURACY);
  }

  public static byte[] incidentReported(
      UUID eventId, UUID incidentRef, String latitude, String longitude, String accuracy) {
    return ("{\"eventId\":\"%s\",\"occurredAt\":\"2026-12-19T10:00:00Z\",\"aggregateId\":\"%s\","
            + "\"aggregateVersion\":1,\"incidentRef\":\"%s\",\"category\":\"ROAD\",\"location\":"
            + "{\"latitude\":%s,\"longitude\":%s,\"accuracyMeters\":%s}}")
        .formatted(eventId, incidentRef, incidentRef, latitude, longitude, accuracy)
        .getBytes(StandardCharsets.UTF_8);
  }
}
