package ec.gob.sumak.geo.adapter.in;

import ec.gob.sumak.contracts.geo.v1.GeoServiceGrpc;
import ec.gob.sumak.contracts.geo.v1.ListParishesRequest;
import ec.gob.sumak.contracts.geo.v1.ListParishesResponse;
import ec.gob.sumak.geo.adapter.GeoTelemetry;
import ec.gob.sumak.geo.application.ParishQueryService;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Inbound adapter of {@code sumak.geo.v1.GeoService}. Only fixed reason codes leave. */
public final class GeoGrpcService extends GeoServiceGrpc.GeoServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(GeoGrpcService.class);
  private static final String SERVICE = "sumak.geo.v1.GeoService";
  private static final String OPERATION = "list_parishes";

  private final ParishQueryService parishes;
  private final GeoTelemetry telemetry;

  public GeoGrpcService(ParishQueryService parishes, GeoTelemetry telemetry) {
    this.parishes = parishes;
    this.telemetry = telemetry;
  }

  @Override
  public void listParishes(
      ListParishesRequest request, StreamObserver<ListParishesResponse> observer) {
    long started = System.nanoTime();
    String inbound = ServiceCredentialInterceptor.INBOUND_CORRELATION_ID.get();
    try (var correlation =
        CorrelationId.open(inbound != null ? inbound : request.getContext().getRequestId())) {
      var span =
          telemetry.start(
              SERVICE + "/ListParishes",
              SpanKind.SERVER,
              ServiceCredentialInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", SERVICE);
      span.setAttribute("rpc.method", "ListParishes");
      ListParishesResponse response = null;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        try {
          var reply = ListParishesResponse.newBuilder();
          for (var parish : parishes.activeParishes()) {
            reply.addParishes(
                ec.gob.sumak.contracts.geo.v1.Parish.newBuilder()
                    .setParishRef(parish.ref().toString())
                    .setCode(parish.code())
                    .setName(parish.name())
                    .setTerritoryVersion(parish.territoryVersion()));
          }
          response = reply.build();
          LOG.atInfo()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
              .log("gRPC call completed");
        } catch (RuntimeException failure) {
          GeoTelemetry.fail(span, failure);
          LOG.atError()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", "PARISHES_UNAVAILABLE")
              .log("gRPC call failed: {}", failure.getClass().getSimpleName());
        }
      } finally {
        span.end();
      }
      if (response == null) {
        observer.onError(
            Status.UNAVAILABLE.withDescription("PARISHES_UNAVAILABLE").asRuntimeException());
      } else {
        observer.onNext(response);
        observer.onCompleted();
      }
    }
  }
}
