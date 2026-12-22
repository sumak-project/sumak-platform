package ec.gob.sumak.incident.application;

import java.util.UUID;

/**
 * A LocationValidated ({@code parishRef} set) or LocationRejected ({@code reasonCode} set) fact.
 * {@code digest} is the SHA-256 of the received bytes.
 */
public record LocationResult(
    UUID eventId,
    String eventType,
    UUID incidentRef,
    long aggregateVersion,
    UUID parishRef,
    String reasonCode,
    String digest) {
  public static final String VALIDATED = "LocationValidated";
  public static final String REJECTED = "LocationRejected";
}
