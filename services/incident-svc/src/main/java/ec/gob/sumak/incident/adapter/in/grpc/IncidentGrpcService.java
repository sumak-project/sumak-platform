package ec.gob.sumak.incident.adapter.in.grpc;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.incident.v1.GetIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.GetIncidentResponse;
import ec.gob.sumak.contracts.incident.v1.IncidentServiceGrpc;
import ec.gob.sumak.contracts.incident.v1.IncidentStatus;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsRequest;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsResponse;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentResponse;
import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.IdempotencyConflictException;
import ec.gob.sumak.incident.application.IncidentNotFoundException;
import ec.gob.sumak.incident.application.IncidentQueryService;
import ec.gob.sumak.incident.application.ReportIncidentCommand;
import ec.gob.sumak.incident.application.ReportIncidentService;
import ec.gob.sumak.incident.application.port.IncidentStoreException;
import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.Incident;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** gRPC adapter. Request content is never logged, traced or echoed in errors. */
final class IncidentGrpcService extends IncidentServiceGrpc.IncidentServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(IncidentGrpcService.class);
  private static final String SERVICE = "sumak.incident.v1.IncidentService";

  private final ReportIncidentService reports;
  private final IncidentQueryService queries;
  private final IncidentTelemetry telemetry;

  IncidentGrpcService(
      ReportIncidentService reports, IncidentQueryService queries, IncidentTelemetry telemetry) {
    this.reports = reports;
    this.queries = queries;
    this.telemetry = telemetry;
  }

  @Override
  public void reportIncident(
      ReportIncidentRequest request, StreamObserver<ReportIncidentResponse> observer) {
    call(
        "ReportIncident",
        "report_incident",
        observer,
        () -> {
          if (!request.hasLocation()) {
            throw new IllegalArgumentException("location is required");
          }
          var point = request.getLocation();
          var incident =
              reports.report(
                  new ReportIncidentCommand(
                      uuid(request.getAccountRef()),
                      request.getCategory(),
                      request.getSummary(),
                      request.getDescription(),
                      new GeoPoint(
                          point.getLatitude(), point.getLongitude(), point.getAccuracyMeters()),
                      request.getWorkRef().isEmpty() ? null : uuid(request.getWorkRef()),
                      uuid(request.getClientOperationId()),
                      uuid(request.getCommandId()),
                      request.getMediaIdsList().stream().map(IncidentGrpcService::uuid).toList()));
          return ReportIncidentResponse.newBuilder()
              .setIncidentRef(incident.id().toString())
              .setStatus(status(incident))
              .setVersion(incident.version())
              .setAcceptedAt(timestamp(incident.createdAt()))
              .build();
        });
  }

  @Override
  public void getIncident(
      GetIncidentRequest request, StreamObserver<GetIncidentResponse> observer) {
    call(
        "GetIncident",
        "get_incident",
        observer,
        () ->
            GetIncidentResponse.newBuilder()
                .setIncident(
                    message(
                        queries.get(uuid(request.getAccountRef()), uuid(request.getIncidentRef()))))
                .build());
  }

  @Override
  public void myIncidents(
      MyIncidentsRequest request, StreamObserver<MyIncidentsResponse> observer) {
    call(
        "MyIncidents",
        "my_incidents",
        observer,
        () -> {
          var page =
              queries.myIncidents(
                  uuid(request.getAccountRef()), request.getFirst(), request.getAfter());
          var response = MyIncidentsResponse.newBuilder().setNextCursor(page.nextCursor());
          page.items().forEach(item -> response.addItems(message(item)));
          return response.build();
        });
  }

  private <R> void call(
      String method, String operation, StreamObserver<R> observer, Supplier<R> work) {
    long started = System.nanoTime();
    try (var correlation =
        CorrelationId.open(ServiceCredentialInterceptor.INBOUND_CORRELATION_ID.get())) {
      var span =
          telemetry.start(
              SERVICE + "/" + method,
              SpanKind.SERVER,
              ServiceCredentialInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", SERVICE);
      span.setAttribute("rpc.method", method);
      StatusRuntimeException failure = null;
      R response = null;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        try {
          response = work.get();
          LOG.atInfo()
              .addKeyValue("operation", operation)
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call completed");
        } catch (RuntimeException error) {
          failure = toStatus(error);
          var code = failure.getStatus().getCode();
          span.setAttribute("rpc.grpc.status_code", (long) code.value());
          if (code == Status.Code.INTERNAL || code == Status.Code.UNAVAILABLE) {
            IncidentTelemetry.fail(span, error);
            LOG.atError()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", code.name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call failed: {}", error.getClass().getName());
          } else {
            LOG.atWarn()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", code.name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call rejected");
          }
        }
      } finally {
        span.end();
      }
      // Reply after the span ended so the caller never observes an unfinished server span.
      if (failure != null) {
        observer.onError(failure);
      } else {
        observer.onNext(response);
        observer.onCompleted();
      }
    }
  }

  private static StatusRuntimeException toStatus(RuntimeException failure) {
    var status =
        switch (failure) {
          case IncidentNotFoundException missing ->
              Status.NOT_FOUND.withDescription("INCIDENT_NOT_FOUND");
          case IdempotencyConflictException conflict ->
              Status.ALREADY_EXISTS.withDescription("IDEMPOTENCY_CONFLICT");
          case IllegalArgumentException invalid ->
              Status.INVALID_ARGUMENT.withDescription("INVALID_ARGUMENT");
          case IncidentStoreException store ->
              Status.UNAVAILABLE.withDescription("STORE_UNAVAILABLE");
          default -> Status.INTERNAL.withDescription("INTERNAL");
        };
    return status.asRuntimeException();
  }

  private static ec.gob.sumak.contracts.incident.v1.Incident message(Incident incident) {
    var builder =
        ec.gob.sumak.contracts.incident.v1.Incident.newBuilder()
            .setIncidentRef(incident.id().toString())
            .setCategory(incident.category())
            .setSummary(incident.summary())
            .setDescription(incident.description())
            .setStatus(status(incident))
            .setVersion(incident.version())
            .setCreatedAt(timestamp(incident.createdAt()))
            .setUpdatedAt(timestamp(incident.updatedAt()));
    incident.mediaIds().forEach(id -> builder.addMediaIds(id.toString()));
    if (incident.parishRef() != null) {
      builder.setParishRef(incident.parishRef().toString());
    }
    if (incident.workRef() != null) {
      builder.setWorkRef(incident.workRef().toString());
    }
    if (incident.reasonCode() != null) {
      builder.setReasonCode(incident.reasonCode());
    }
    return builder.build();
  }

  private static IncidentStatus status(Incident incident) {
    return IncidentStatus.valueOf("INCIDENT_STATUS_" + incident.status().name());
  }

  private static UUID uuid(String value) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("reference must be a UUID", invalid);
    }
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
