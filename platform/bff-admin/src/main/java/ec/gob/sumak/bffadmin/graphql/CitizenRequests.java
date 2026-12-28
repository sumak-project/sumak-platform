package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.contracts.geo.v1.ListParishesRequest;
import ec.gob.sumak.contracts.incident.v1.GeoPoint;
import ec.gob.sumak.contracts.incident.v1.GetIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsRequest;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentRequest;

/**
 * Translates the verified caller and GraphQL arguments into backend requests. The account is always
 * the {@code sub} of the verified token, never an argument. Only the shape of values is checked;
 * lengths, ranges and ownership belong to incident-svc.
 */
final class CitizenRequests {
  /** Same bound as incident-svc. */
  static final int MAX_PAGE_SIZE = 50;

  record ReportIncidentInput(
      String category,
      String summary,
      String description,
      GeoInput geo,
      String workRef,
      String clientOperationId,
      String commandId,
      java.util.List<String> mediaIds) {
    /** The text is personal data: {@code toString} never prints it. */
    @Override
    public String toString() {
      return "ReportIncidentInput";
    }
  }

  /** Restricted personal data: {@code toString} never prints the point. */
  record GeoInput(double latitude, double longitude, double accuracyMeters) {
    @Override
    public String toString() {
      return "GeoInput";
    }
  }

  private CitizenRequests() {}

  static ReportIncidentRequest.Builder report(CallContext caller, ReportIncidentInput input) {
    var request =
        ReportIncidentRequest.newBuilder()
            .setAccountRef(Wire.subject(caller))
            .setCategory(input.category())
            .setSummary(input.summary())
            .setDescription(input.description())
            .setLocation(
                GeoPoint.newBuilder()
                    .setLatitude(input.geo().latitude())
                    .setLongitude(input.geo().longitude())
                    .setAccuracyMeters(input.geo().accuracyMeters()))
            .setClientOperationId(Wire.uuid(input.clientOperationId()))
            .setCommandId(Wire.uuid(input.commandId()));
    if (input.workRef() != null) {
      request.setWorkRef(Wire.uuid(input.workRef()));
    }
    if (input.mediaIds() != null) {
      input.mediaIds().forEach(id -> request.addMediaIds(Wire.uuid(id)));
    }
    return request;
  }

  static GetIncidentRequest.Builder incident(CallContext caller, String incidentId) {
    return GetIncidentRequest.newBuilder()
        .setAccountRef(Wire.subject(caller))
        .setIncidentRef(Wire.uuid(incidentId));
  }

  static MyIncidentsRequest.Builder mine(CallContext caller, int first, String after) {
    if (first < 1 || first > MAX_PAGE_SIZE) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var request =
        MyIncidentsRequest.newBuilder().setAccountRef(Wire.subject(caller)).setFirst(first);
    if (after != null) {
      // An empty value means "no cursor" on the wire and would restart the listing.
      if (after.isEmpty()) {
        throw new ApiError(ApiError.Code.VALIDATION_FAILED);
      }
      request.setAfter(after);
    }
    return request;
  }

  static ListParishesRequest.Builder parishes() {
    return ListParishesRequest.newBuilder();
  }
}
