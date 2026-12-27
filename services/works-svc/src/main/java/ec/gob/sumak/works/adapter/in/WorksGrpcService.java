package ec.gob.sumak.works.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkResponse;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherResponse;
import ec.gob.sumak.contracts.works.v1.WorkCard;
import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksResponse;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.AuthorizeWorksAccessService;
import ec.gob.sumak.works.application.PublishWorkCommand;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.RegisterPaymentVoucherCommand;
import ec.gob.sumak.works.application.RegisterPaymentVoucherService;
import ec.gob.sumak.works.domain.Work;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.works.v1.WorksService}. Every call is authorized here with the
 * caller's access token, whatever a gateway or BFF already checked.
 */
public final class WorksGrpcService extends WorksServiceGrpc.WorksServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(WorksGrpcService.class);
  private static final String SERVICE = "sumak.works.v1.WorksService";

  private final AuthorizeWorksAccessService access;
  private final PublishWorkService publication;
  private final PublishedWorksQueryService works;
  private final RegisterPaymentVoucherService vouchers;
  private final WorksTelemetry telemetry;

  public WorksGrpcService(
      AuthorizeWorksAccessService access,
      PublishWorkService publication,
      PublishedWorksQueryService works,
      RegisterPaymentVoucherService vouchers,
      WorksTelemetry telemetry) {
    this.access = access;
    this.publication = publication;
    this.works = works;
    this.vouchers = vouchers;
    this.telemetry = telemetry;
  }

  @Override
  public void publishWork(
      PublishWorkRequest request, StreamObserver<PublishWorkResponse> observer) {
    handle(
        "PublishWork",
        observer,
        () -> {
          var caller = access.requirePublisher(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new PublishWorkCommand(
                  uuid(request.getWorkRef()),
                  request.getExpectedVersion(),
                  uuid(request.getCommandId()),
                  optionalUuid(request.getIncidentRef()));
          var result = publication.publish(command, caller);
          return PublishWorkResponse.newBuilder()
              .setWorkRef(result.workRef().toString())
              .setPublicationVersion(result.publicationVersion())
              .setVersion(result.version())
              .build();
        });
  }

  @Override
  public void works(WorksRequest request, StreamObserver<WorksResponse> observer) {
    handle(
        "Works",
        observer,
        () -> {
          access.requireRead(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var page =
              works.page(
                  optionalUuid(request.getParishRef()), request.getFirst(), request.getAfter());
          return WorksResponse.newBuilder()
              .addAllItems(page.items().stream().map(WorksGrpcService::card).toList())
              .setNextCursor(page.nextCursor())
              .build();
        });
  }

  @Override
  public void registerPaymentVoucher(
      RegisterPaymentVoucherRequest request,
      StreamObserver<RegisterPaymentVoucherResponse> observer) {
    handle(
        "RegisterPaymentVoucher",
        observer,
        () -> {
          var caller = access.requirePublisher(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new RegisterPaymentVoucherCommand(
                  uuid(request.getCertificateRef()),
                  uuid(request.getWorkRef()),
                  uuid(request.getLineRef()),
                  uuid(request.getRequestRef()),
                  amount(request.getClaimedAmount()));
          var result = vouchers.register(command, caller);
          return RegisterPaymentVoucherResponse.newBuilder()
              .setCertificateRef(result.certificateRef().toString())
              .setRequestRef(result.requestRef().toString())
              .setState(result.state().name())
              .setVersion(result.version())
              .build();
        });
  }

  private static BigDecimal amount(String value) {
    try {
      return new BigDecimal(value);
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("claimed_amount is not a decimal", invalid);
    }
  }

  private static WorkCard card(Work work) {
    var card =
        WorkCard.newBuilder()
            .setWorkRef(work.id().toString())
            .setTitle(work.title())
            .setParishRef(work.parishRef().toString())
            .setPublicationVersion(work.publicationVersion())
            .setPublishedAt(
                Timestamp.newBuilder()
                    .setSeconds(work.publishedAt().getEpochSecond())
                    .setNanos(work.publishedAt().getNano()));
    if (work.incidentRef() != null) {
      card.setIncidentRef(work.incidentRef().toString());
    }
    return card.build();
  }

  private static UUID uuid(String value) {
    // UUID.fromString accepts shortened groups; the canonical form is required.
    var parsed = UUID.fromString(value);
    if (!parsed.toString().equalsIgnoreCase(value)) {
      throw new IllegalArgumentException("not a UUID");
    }
    return parsed;
  }

  private static UUID optionalUuid(String value) {
    return value.isEmpty() ? null : uuid(value);
  }

  /** Correlation and span scope of one call. The reply is sent after the span ended. */
  private <T> void handle(String operation, StreamObserver<T> observer, Supplier<T> call) {
    try (var scope = CorrelationId.open(BearerTokenInterceptor.INBOUND_CORRELATION_ID.get())) {
      var span =
          telemetry.start(
              SERVICE + "/" + operation,
              SpanKind.SERVER,
              BearerTokenInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", SERVICE);
      span.setAttribute("rpc.method", operation);
      long started = System.nanoTime();
      Runnable reply;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        LOG.atDebug().addKeyValue("operation", operation).log("gRPC call started");
        try {
          T response = call.get();
          span.setAttribute("rpc.grpc.status_code", 0L);
          LOG.atInfo()
              .addKeyValue("operation", operation)
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call completed");
          reply =
              () -> {
                observer.onNext(response);
                observer.onCompleted();
              };
        } catch (RuntimeException failure) {
          var status = GrpcErrorMapper.toStatus(failure);
          var code = status.getStatus().getCode();
          span.setAttribute("rpc.grpc.status_code", (long) code.value());
          if (code == Status.Code.INTERNAL || code == Status.Code.UNAVAILABLE) {
            WorksTelemetry.fail(span, failure);
            LOG.atError()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", code.name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call failed: {}", failure.getClass().getName());
          } else {
            LOG.atWarn()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", code.name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call rejected");
          }
          reply = () -> observer.onError(status);
        }
      } finally {
        span.end();
      }
      reply.run();
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
