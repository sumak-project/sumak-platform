package ec.gob.sumak.incident.application;

import ec.gob.sumak.incident.domain.GeoPoint;
import java.util.List;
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
    UUID commandId,
    List<UUID> mediaIds) {
  /** A report without media references. */
  public ReportIncidentCommand(
      UUID accountRef,
      String category,
      String summary,
      String description,
      GeoPoint location,
      UUID workRef,
      UUID clientOperationId,
      UUID commandId) {
    this(
        accountRef,
        category,
        summary,
        description,
        location,
        workRef,
        clientOperationId,
        commandId,
        List.of());
  }

  public ReportIncidentCommand {
    mediaIds = mediaIds == null ? List.of() : mediaIds;
  }

  @Override
  public String toString() {
    return "ReportIncidentCommand[commandId=" + commandId + "]";
  }
}
