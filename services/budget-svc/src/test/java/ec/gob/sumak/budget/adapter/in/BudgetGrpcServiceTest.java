package ec.gob.sumak.budget.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.budget.adapter.TestTelemetry;
import ec.gob.sumak.budget.application.AddBudgetLineService;
import ec.gob.sumak.budget.application.AddBudgetProgramService;
import ec.gob.sumak.budget.application.AddFundingSourceService;
import ec.gob.sumak.budget.application.AuthorizeBudgetAccessService;
import ec.gob.sumak.budget.application.CloseFiscalYearService;
import ec.gob.sumak.budget.application.CreateBudgetVersionService;
import ec.gob.sumak.budget.application.CreateFiscalYearService;
import ec.gob.sumak.budget.application.InMemoryBudget;
import ec.gob.sumak.budget.application.PublishBudgetVersionService;
import ec.gob.sumak.budget.application.PublishedBudgetsQueryService;
import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CallerAuthority;
import ec.gob.sumak.budget.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.budget.application.port.CallerRejectedException;
import ec.gob.sumak.budget.application.port.InstitutionalRole;
import ec.gob.sumak.budget.application.port.RoleGrant;
import ec.gob.sumak.contracts.budget.v1.AddBudgetLineRequest;
import ec.gob.sumak.contracts.budget.v1.AddBudgetProgramRequest;
import ec.gob.sumak.contracts.budget.v1.AddFundingSourceRequest;
import ec.gob.sumak.contracts.budget.v1.BudgetServiceGrpc;
import ec.gob.sumak.contracts.budget.v1.CloseFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.CreateBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.CreateFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.FundingKind;
import ec.gob.sumak.contracts.budget.v1.PublishBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;
import ec.gob.sumak.support.BearerTokenInterceptor;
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
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of the budget slice, including its security refusals. */
class BudgetGrpcServiceTest {
  private final InMemoryBudget store = new InMemoryBudget();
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
              token.equals("writer")
                  ? InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR
                  : InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
          return new Caller(account, List.of(new RoleGrant(role, "GLOBAL")));
        };
    var service =
        new BudgetGrpcService(
            new AuthorizeBudgetAccessService(authority),
            new CreateFiscalYearService(store, store, store),
            new CreateBudgetVersionService(store, store, store, store),
            new AddFundingSourceService(store, store, store, store),
            new AddBudgetProgramService(store, store, store, store),
            new AddBudgetLineService(store, store, store, store, store, store, store, store),
            new PublishBudgetVersionService(store, store, store, store, store, Clock.systemUTC()),
            new CloseFiscalYearService(store, store, store),
            new PublishedBudgetsQueryService(store),
            otel.telemetry);
    var name = "budget-" + UUID.randomUUID();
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

  private BudgetServiceGrpc.BudgetServiceBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(BearerTokenInterceptor.AUTHORIZATION, "Bearer " + token);
    }
    return BudgetServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static String id() {
    return UUID.randomUUID().toString();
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
                assertThat(info.unpack(ErrorInfo.class).getDomain()).isEqualTo("budget.sumak");
              } catch (com.google.protobuf.InvalidProtocolBufferException broken) {
                throw new AssertionError(broken);
              }
            });
  }

  @Test
  void buildsAndPublishesABudgetEndToEndThroughTheContract() {
    var writer = stub("writer");
    var year =
        writer.createFiscalYear(
            CreateFiscalYearRequest.newBuilder().setYear(2026).setCommandId(id()).build());
    var version =
        writer.createBudgetVersion(
            CreateBudgetVersionRequest.newBuilder()
                .setFiscalYearRef(year.getResourceRef())
                .setCommandId(id())
                .build());
    var source =
        writer.addFundingSource(
            AddFundingSourceRequest.newBuilder()
                .setFiscalYearRef(year.getResourceRef())
                .setCode("TAX-1")
                .setName("Synthetic tax")
                .setKind(FundingKind.FUNDING_KIND_TAX)
                .setEstimatedAmount("1000.00")
                .setCommandId(id())
                .build());
    var program =
        writer.addBudgetProgram(
            AddBudgetProgramRequest.newBuilder()
                .setFiscalYearRef(year.getResourceRef())
                .setCode("P-1")
                .setName("Roads")
                .setCommandId(id())
                .build());
    var classifier = store.classifierItem();
    writer.addBudgetLine(
        AddBudgetLineRequest.newBuilder()
            .setBudgetVersionRef(version.getResourceRef())
            .setProgramRef(program.getResourceRef())
            .setClassifierItemRef(classifier.toString())
            .setFundingSourceRef(source.getResourceRef())
            .setInitialAmount("100")
            .setCodifiedAmount("100.50")
            .setCommittedAmount("80")
            .setAccruedAmount("60")
            .setPaidAmount("10")
            .setCommandId(id())
            .build());

    var published =
        writer.publishBudgetVersion(
            PublishBudgetVersionRequest.newBuilder()
                .setBudgetVersionRef(version.getResourceRef())
                .setExpectedVersion(1)
                .setCommandId(id())
                .build());
    var page = stub("reader").publishedBudgets(PublishedBudgetsRequest.getDefaultInstance());

    assertThat(version.getSequence()).isEqualTo(1);
    assertThat(published.getSequence()).isEqualTo(1);
    assertThat(published.getVersion()).isEqualTo(2);
    assertThat(page.getItemsList())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.getYear()).isEqualTo(2026);
              assertThat(item.getTotalCodified()).isEqualTo("100.50");
              assertThat(item.getLineCount()).isEqualTo(1);
              assertThat(item.hasPublishedAt()).isTrue();
            });
    var closed =
        writer.closeFiscalYear(
            CloseFiscalYearRequest.newBuilder()
                .setFiscalYearRef(year.getResourceRef())
                .setExpectedVersion(1)
                .setCommandId(id())
                .build());
    assertThat(closed.getVersion()).isEqualTo(2);
    refused(
        () ->
            writer.createBudgetVersion(
                CreateBudgetVersionRequest.newBuilder()
                    .setFiscalYearRef(year.getResourceRef())
                    .setCommandId(id())
                    .build()),
        Code.FAILED_PRECONDITION,
        "FISCAL_YEAR_CLOSED");
    assertThat(otel.exporter.getFinishedSpanItems()).isNotEmpty();
  }

  @Test
  void refusesAnonymousAndUnprivilegedCallers() {
    var create = CreateFiscalYearRequest.newBuilder().setYear(2026).setCommandId(id()).build();

    refused(() -> stub(null).createFiscalYear(create), Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    refused(
        () -> stub(null).publishedBudgets(PublishedBudgetsRequest.getDefaultInstance()),
        Code.UNAUTHENTICATED,
        "UNAUTHENTICATED");
    refused(
        () -> stub("reader").createFiscalYear(create),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
    assertThat(store.years).isEmpty();
  }

  @Test
  void mapsDomainFailuresToSanitizedStatuses() {
    var stub = stub("writer");
    var year = store.year(2026);
    var version = store.draftVersion(year);

    refused(
        () ->
            stub.createBudgetVersion(
                CreateBudgetVersionRequest.newBuilder()
                    .setFiscalYearRef(id())
                    .setCommandId(id())
                    .build()),
        Code.NOT_FOUND,
        "FISCAL_YEAR_NOT_FOUND");
    refused(
        () ->
            stub.publishBudgetVersion(
                PublishBudgetVersionRequest.newBuilder()
                    .setBudgetVersionRef(version.id().toString())
                    .setExpectedVersion(9)
                    .setCommandId(id())
                    .build()),
        Code.ABORTED,
        "VERSION_CONFLICT");
    var command = CreateFiscalYearRequest.newBuilder().setYear(2030).setCommandId(id()).build();
    stub.createFiscalYear(command);
    refused(
        () -> stub.createFiscalYear(command.toBuilder().setYear(2031).build()),
        Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT");
    refused(
        () ->
            stub.createFiscalYear(
                CreateFiscalYearRequest.newBuilder().setYear(2030).setCommandId(id()).build()),
        Code.ALREADY_EXISTS,
        "ALREADY_EXISTS");
    stub.publishBudgetVersion(
        PublishBudgetVersionRequest.newBuilder()
            .setBudgetVersionRef(version.id().toString())
            .setExpectedVersion(1)
            .setCommandId(id())
            .build());
    refused(
        () ->
            stub.publishBudgetVersion(
                PublishBudgetVersionRequest.newBuilder()
                    .setBudgetVersionRef(version.id().toString())
                    .setExpectedVersion(2)
                    .setCommandId(id())
                    .build()),
        Code.FAILED_PRECONDITION,
        "BUDGET_VERSION_NOT_DRAFT");
  }

  @Test
  void refusesMalformedRequestsAndBrokenAmounts() {
    var stub = stub("writer");
    var year = store.year(2026);
    var version = store.draftVersion(year);
    var line =
        AddBudgetLineRequest.newBuilder()
            .setBudgetVersionRef(version.id().toString())
            .setProgramRef(id())
            .setClassifierItemRef(id())
            .setFundingSourceRef(id())
            .setInitialAmount("0")
            .setCodifiedAmount("10")
            .setCommittedAmount("5")
            .setAccruedAmount("6")
            .setPaidAmount("0")
            .setCommandId(id())
            .build();

    refused(
        () -> stub.createFiscalYear(CreateFiscalYearRequest.newBuilder().setYear(1).build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () ->
            stub.createFiscalYear(
                CreateFiscalYearRequest.newBuilder().setYear(2026).setCommandId("x").build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () -> stub.addBudgetLine(line.toBuilder().setCodifiedAmount("ten").build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () ->
            stub.addFundingSource(
                AddFundingSourceRequest.newBuilder()
                    .setFiscalYearRef(year.id().toString())
                    .setCode("A")
                    .setName("n")
                    .setEstimatedAmount("1")
                    .setCommandId(id())
                    .build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () ->
            stub("reader")
                .publishedBudgets(PublishedBudgetsRequest.newBuilder().setFirst(51).build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void theInvariantViolationHasItsOwnReason() {
    var stub = stub("writer");
    var year = store.year(2026);
    var version = store.draftVersion(year);

    refused(
        () ->
            stub.addBudgetLine(
                AddBudgetLineRequest.newBuilder()
                    .setBudgetVersionRef(version.id().toString())
                    .setProgramRef(id())
                    .setClassifierItemRef(id())
                    .setFundingSourceRef(id())
                    .setInitialAmount("0")
                    .setCodifiedAmount("10")
                    .setCommittedAmount("5")
                    .setAccruedAmount("6")
                    .setPaidAmount("0")
                    .setCommandId(id())
                    .build()),
        Code.INVALID_ARGUMENT,
        "BUDGET_INVARIANT_VIOLATED");
  }

  @Test
  void dependencyFailuresAreUnavailableOrInternalWithoutDetails() {
    var call = PublishedBudgetsRequest.getDefaultInstance();

    authorityFailure = new CallerAuthorityUnavailableException();
    refused(() -> stub("t").publishedBudgets(call), Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
    authorityFailure = new CallerRejectedException(CallerRejectedException.Reason.UNAUTHENTICATED);
    refused(() -> stub("t").publishedBudgets(call), Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    authorityFailure = new BudgetStoreException(new RuntimeException("secret sql"));
    refused(() -> stub("t").publishedBudgets(call), Code.UNAVAILABLE, "STORE_UNAVAILABLE");
    authorityFailure = new IllegalStateException("secret value");
    refused(() -> stub("t").publishedBudgets(call), Code.INTERNAL, "INTERNAL");
  }
}
