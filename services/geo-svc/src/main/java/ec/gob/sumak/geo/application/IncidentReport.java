package ec.gob.sumak.geo.application;

import ec.gob.sumak.geo.domain.GeoPoint;
import java.util.UUID;

/** The {@code IncidentReported} fact as geo needs it; {@code payloadDigest} covers its bytes. */
public record IncidentReport(
    UUID eventId, UUID incidentRef, long aggregateVersion, GeoPoint point, String payloadDigest) {}
