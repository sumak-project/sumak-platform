package ec.gob.sumak.works.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.works.v1.CreateWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.UpdateWorkProgressRequest;
import ec.gob.sumak.contracts.works.v1.WorkInput;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc;
import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.works.adapter.TestTelemetry;
import ec.gob.sumak.works.application.AuthorizeWorksAccessService;
import ec.gob.sumak.works.application.InMemoryVouchers;
import ec.gob.sumak.works.application.InMemoryWorks;
import ec.gob.sumak.works.application.ManageWorkService;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.RegisterPaymentVoucherService;
import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CallerAuthority;
import ec.gob.sumak.works.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.works.application.port.CallerRejectedException;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import ec.gob.sumak.works.application.port.WorkStoreException;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import io.opentelemetry.api.trace.SpanKind;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of the works slice, including its security refusals. */
class WorksGrpcServiceTest {
  private final InMemoryWorks store = new InMemoryWorks();
  private final InMemoryVouchers vouchers = new InMemoryVouchers();
  private final UUID parish = UUID.randomUUID();
  private final UUID account = UUID.randomUUID();
  private RuntimeException authorityFailure;
  private Server server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() throws Exception {
    otel = new TestTelemetry();
    CallerAuthority authority =
        token -> {
          if (authorityFailure != null) {
            throw authorityFailure;
          }
          var role =
              token.equals("publisher")
                  ? InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR
                  : InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
          return new Caller(account, List.of(new RoleGrant(role, "GLOBAL")));
        };
    var service =
        new WorksGrpcService(
            new AuthorizeWorksAccessService(authority),
            new PublishWorkService(store, store, store, store, Clock.systemUTC()),
            new PublishedWorksQueryService(store),
            new RegisterPaymentVoucherService(
                store, vouchers, vouchers, store, Clock.systemUTC(), UUID::randomUUID),
            new ManageWorkService(
                store, store, store, store, Clock.systemUTC(), UUID::randomUUID),
            otel.telemetry);
    var name = "works-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(ServerInterceptors.intercept(service, new BearerTokenInterceptor()))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
    otel.close();
  }

  private WorksServiceGrpc.WorksServiceBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(BearerTokenInterceptor.AUTHORIZATION, "Bearer " + token);
    }
    headers.put(
        Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER),
        "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
    return WorksServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private PublishWorkRequest request(UUID work) {
    return PublishWorkRequest.newBuilder()
        .setWorkRef(work.toString())
        .setExpectedVersion(1)
        .setCommandId(UUID.randomUUID().toString())
        .build();
  }

  private static void refused(Runnable call, Code code, String reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(code);
              try {
                var info = StatusProto.fromThrowable(failure).getDetails(0);
                assertThat(info.unpack(ErrorInfo.class).getReason()).isEqualTo(reason);
                assertThat(info.unpack(ErrorInfo.class).getDomain()).isEqualTo("works.sumak");
              } catch (com.google.protobuf.InvalidProtocolBufferException broken) {
                throw new AssertionError(broken);
              }
            });
  }

  @Test
  void publishesADraftAndListsItWithTheCallersTrace() {
    var work = store.draft(parish);

    var response = stub("publisher").publishWork(request(work.id()));
    var page = stub("reader").works(WorksRequest.getDefaultInstance());

    assertThat(response.getPublicationVersion()).isEqualTo(1);
    assertThat(response.getVersion()).isEqualTo(2);
    assertThat(page.getItemsList())
        .singleElement()
        .satisfies(
            card -> {
              assertThat(card.getWorkRef()).isEqualTo(work.id().toString());
              assertThat(card.getParishRef()).isEqualTo(parish.toString());
              assertThat(card.hasPublishedAt()).isTrue();
              assertThat(card.getIncidentRef()).isEmpty();
            });
    assertThat(page.getNextCursor()).isEmpty();
    assertThat(otel.exporter.getFinishedSpanItems())
        .hasSize(2)
        .allSatisfy(
            span -> {
              assertThat(span.getKind()).isEqualTo(SpanKind.SERVER);
              assertThat(span.getTraceId()).isEqualTo("0af7651916cd43dd8448eb211c80319c");
            });
  }

  @Test
  void refusesAnonymousAndUnprivilegedCallers() {
    var work = store.draft(parish);

    refused(
        () -> stub(null).publishWork(request(work.id())), Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    refused(
        () -> stub(null).works(WorksRequest.getDefaultInstance()),
        Code.UNAUTHENTICATED,
        "UNAUTHENTICATED");
    refused(
        () -> stub("reader").publishWork(request(work.id())),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
    assertThat(store.events).isEmpty();
  }

  @Test
  void mapsDomainFailuresToSanitizedStatuses() {
    var work = store.draft(parish);
    var stub = stub("publisher");

    refused(() -> stub.publishWork(request(UUID.randomUUID())), Code.NOT_FOUND, "WORK_NOT_FOUND");
    refused(
        () -> stub.publishWork(request(work.id()).toBuilder().setExpectedVersion(9).build()),
        Code.ABORTED,
        "VERSION_CONFLICT");
    var accepted = request(work.id());
    stub.publishWork(accepted);
    refused(
        () ->
            stub.publishWork(
                accepted.toBuilder().setIncidentRef(UUID.randomUUID().toString()).build()),
        Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT");
    refused(
        () -> stub.publishWork(request(work.id()).toBuilder().setExpectedVersion(2).build()),
        Code.FAILED_PRECONDITION,
        "WORK_NOT_PUBLISHABLE");
  }

  @Test
  void refusesMalformedRequests() {
    var work = store.draft(parish);
    var stub = stub("publisher");
    var valid = request(work.id());

    for (var bad :
        List.of(
            valid.toBuilder().setWorkRef("1-1-1-1-1").build(),
            valid.toBuilder().setCommandId("").build(),
            valid.toBuilder().setExpectedVersion(0).build(),
            valid.toBuilder().setIncidentRef("x").build())) {
      refused(() -> stub.publishWork(bad), Code.INVALID_ARGUMENT, "INVALID_REQUEST");
    }
    refused(
        () -> stub.works(WorksRequest.newBuilder().setFirst(51).build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void dependencyFailuresAreUnavailableOrInternalWithoutDetails() {
    var call = WorksRequest.getDefaultInstance();

    authorityFailure = new CallerAuthorityUnavailableException();
    refused(() -> stub("t").works(call), Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
    authorityFailure = new CallerRejectedException(CallerRejectedException.Reason.UNAUTHENTICATED);
    refused(() -> stub("t").works(call), Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    authorityFailure = new WorkStoreException(new RuntimeException("secret sql"));
    refused(() -> stub("t").works(call), Code.UNAVAILABLE, "STORE_UNAVAILABLE");
    authorityFailure = new IllegalStateException("secret value");
    refused(() -> stub("t").works(call), Code.INTERNAL, "INTERNAL");
  }

  private RegisterPaymentVoucherRequest voucher(UUID work, String amount) {
    return RegisterPaymentVoucherRequest.newBuilder()
        .setCertificateRef(UUID.randomUUID().toString())
        .setWorkRef(work.toString())
        .setLineRef(UUID.randomUUID().toString())
        .setRequestRef(UUID.randomUUID().toString())
        .setClaimedAmount(amount)
        .build();
  }

  @Test
  void registersAVoucherOnAPublishedWorkAndReplaysIt() {
    var work = store.publishedAt(parish, Instant.parse("2026-12-27T10:00:00Z"));
    var request = voucher(work.id(), "125.50");

    var first = stub("publisher").registerPaymentVoucher(request);
    var replay = stub("publisher").registerPaymentVoucher(request);

    assertThat(first.getState()).isEqualTo("PENDING_FUNDS");
    assertThat(first.getVersion()).isEqualTo(1);
    assertThat(first.getRequestRef()).isEqualTo(request.getRequestRef());
    assertThat(replay).isEqualTo(first);
    assertThat(vouchers.events).hasSize(1);
  }

  @Test
  void mapsVoucherFailuresToSanitizedStatuses() {
    var draft = store.draft(parish);
    var published = store.publishedAt(parish, Instant.parse("2026-12-27T10:00:00Z"));
    var stub = stub("publisher");
    var accepted = voucher(published.id(), "10.00");
    stub.registerPaymentVoucher(accepted);

    refused(
        () -> stub.registerPaymentVoucher(voucher(draft.id(), "1.00")),
        Code.FAILED_PRECONDITION,
        "WORK_NOT_PUBLISHED");
    refused(
        () -> stub.registerPaymentVoucher(accepted.toBuilder().setClaimedAmount("11.00").build()),
        Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT");
    refused(
        () -> stub.registerPaymentVoucher(voucher(UUID.randomUUID(), "1.00")),
        Code.NOT_FOUND,
        "WORK_NOT_FOUND");
    refused(
        () -> stub("reader").registerPaymentVoucher(accepted),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
    for (var amount : List.of("0", "-1", "1.001", "abc", "")) {
      refused(
          () -> stub.registerPaymentVoucher(voucher(published.id(), amount)),
          Code.INVALID_ARGUMENT,
          "INVALID_REQUEST");
    }
  }

  private static WorkInput input(String cup, UUID parish) {
    return WorkInput.newBuilder()
        .setTitle("Obra")
        .setDescription("Descripcion")
        .setCup(cup)
        .setParishRef(parish.toString())
        .setProgramRef(UUID.randomUUID().toString())
        .setBudgetLineRef(UUID.randomUUID().toString())
        .setSectorName("Centro")
        .setCategoryName("Vialidad")
        .setWorkType("ROAD")
        .setFiscalYear(2026)
        .setPlannedStart("2026-05-25")
        .setPlannedEnd("2026-08-25")
        .setPlannedAmount("22000.00")
        .setSupervisorName("Ing. Perez")
        .build();
  }

  @Test
  void managersCreateAndCitizensCannotButAnyAccountReadsPublicWorks() {
    var command = UUID.randomUUID().toString();
    var created =
        stub("publisher")
            .createWork(
                CreateWorkRequest.newBuilder()
                    .setCommandId(command)
                    .setWork(input("SYN-1", parish))
                    .build());
    assertThat(created.getVersion()).isEqualTo(1);

    refused(
        () ->
            stub("reader")
                .createWork(
                    CreateWorkRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setWork(input("SYN-2", parish))
                        .build()),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
    refused(
        () ->
            stub("publisher")
                .createWork(
                    CreateWorkRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setWork(input("SYN-1", parish))
                        .build()),
        Code.ALREADY_EXISTS,
        "DUPLICATE_CUP");
    refused(
        () ->
            stub("publisher")
                .createWork(
                    CreateWorkRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setWork(input("SYN-3", parish).toBuilder().setPlannedStart("bad"))
                        .build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () -> stub(null).publicWorks(WorksRequest.getDefaultInstance()),
        Code.UNAUTHENTICATED,
        "UNAUTHENTICATED");

    var work = store.works.get(UUID.fromString(created.getWorkRef()));
    store.works.put(work.id(), work.publish(null, Instant.now()));
    var page = stub("citizen").publicWorks(WorksRequest.getDefaultInstance());
    assertThat(page.getItemsList())
        .singleElement()
        .satisfies(
            card -> {
              assertThat(card.getCup()).isEqualTo("SYN-1");
              assertThat(card.getPlannedAmount()).isEqualTo("22000.00");
              assertThat(card.getRemainingAmount()).isEqualTo("22000.00");
              assertThat(card.getTermMonths()).isEqualTo(3);
              assertThat(card.getStatus()).isEqualTo("PLANNED");
            });
  }

  @Test
  void progressUpdateReturnsTheNewVersion() {
    var created =
        stub("publisher")
            .createWork(
                CreateWorkRequest.newBuilder()
                    .setCommandId(UUID.randomUUID().toString())
                    .setWork(input("SYN-1", parish))
                    .build());
    var work = store.works.get(UUID.fromString(created.getWorkRef()));
    var published = work.publish(null, Instant.now());
    store.works.put(work.id(), published);

    var response =
        stub("publisher")
            .updateWorkProgress(
                UpdateWorkProgressRequest.newBuilder()
                    .setWorkRef(work.id().toString())
                    .setExpectedVersion(published.version())
                    .setCommandId(UUID.randomUUID().toString())
                    .setPhysicalProgress(45)
                    .setFinancialProgress(60)
                    .setPhase(1)
                    .build());

    assertThat(response.getVersion()).isEqualTo(published.version() + 1);
    assertThat(store.works.get(work.id()).profile().remainingAmount())
        .isEqualByComparingTo("8800.00");
  }
}
