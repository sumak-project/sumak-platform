package ec.gob.sumak.bffadmin.citizen;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.backend.ResilientCalls;
import ec.gob.sumak.contracts.incident.v1.GetIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.GetIncidentResponse;
import ec.gob.sumak.contracts.incident.v1.IncidentServiceGrpc;
import ec.gob.sumak.contracts.incident.v1.IncidentServiceGrpc.IncidentServiceFutureStub;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsRequest;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsResponse;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentResponse;
import ec.gob.sumak.contracts.incident.v1.RequestContext;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.incident.v1.IncidentService}. incident-svc authenticates this BFF with a
 * service token, never with the user token; the account is always the subject of the verified user
 * token. {@code ReportIncident} is retried because incident-svc deduplicates it by command id.
 * Without a service token no channel is opened and every operation answers {@code UNAVAILABLE}.
 */
public final class IncidentBackend implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(IncidentBackend.class);

  private final GrpcClient client;
  private final ResilientCalls resilience;

  IncidentBackend(
      String target,
      String serviceToken,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      ResilienceTelemetry resilienceTelemetry) {
    if (serviceToken == null || serviceToken.isBlank()) {
      this.client = null;
      LOG.atWarn()
          .addKeyValue("operation", "configure_incident_backend")
          .log("incident service token not configured; its operations are unavailable");
    } else {
      this.client =
          new GrpcClient(
              "incident", target, queryDeadline, commandDeadline, telemetry, serviceToken.strip());
    }
    this.resilience = new ResilientCalls("incident", resilienceTelemetry);
  }

  public Mono<ReportIncidentResponse> reportIncident(
      CallContext caller, ReportIncidentRequest.Builder request) {
    return call(
        true,
        "REPORT_INCIDENT",
        caller,
        (stub, context) -> stub.reportIncident(request.setContext(context).build()));
  }

  public Mono<GetIncidentResponse> incident(
      CallContext caller, GetIncidentRequest.Builder request) {
    return call(
        false,
        "GET_INCIDENT",
        caller,
        (stub, context) -> stub.getIncident(request.setContext(context).build()));
  }

  public Mono<MyIncidentsResponse> myIncidents(
      CallContext caller, MyIncidentsRequest.Builder request) {
    return call(
        false,
        "MY_INCIDENTS",
        caller,
        (stub, context) -> stub.myIncidents(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      boolean command,
      String operation,
      CallContext caller,
      BiFunction<IncidentServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    if (client == null) {
      LOG.atWarn()
          .addKeyValue("operation", operation)
          .addKeyValue("correlation_id", caller.correlationId())
          .addKeyValue("error_code", ApiError.Code.UNAVAILABLE.name())
          .log("incident backend not configured");
      return Mono.error(new ApiError(ApiError.Code.UNAVAILABLE));
    }
    var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
    return resilience.idempotent(
        caller,
        () ->
            command
                ? client.command(
                    operation,
                    caller,
                    IncidentServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context))
                : client.query(
                    operation,
                    caller,
                    IncidentServiceGrpc::newFutureStub,
                    stub -> invocation.apply(stub, context)));
  }

  @Override
  public void close() {
    if (client != null) {
      client.close();
    }
  }
}
