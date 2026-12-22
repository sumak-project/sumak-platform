package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.domain.GeoPoint;
import java.util.UUID;

/** A report of the account {@code accountRef}; {@code workRef} is null when absent. */
public record ReportIncidentCommand(
    UUID accountRef,
    String category,
    String summary,
    String description,
    GeoPoint location,
    UUID workRef,
    UUID clientOperationId,
    UUID commandId) {
  @Override
  public String toString() {
    return "ReportIncidentCommand[commandId=" + commandId + "]";
  }
}
