package ec.gob.sumak.budget.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.budget.adapter.BudgetTelemetry;
import ec.gob.sumak.budget.application.AddBudgetLineService;
import ec.gob.sumak.budget.application.AddBudgetProgramService;
import ec.gob.sumak.budget.application.AddFundingSourceService;
import ec.gob.sumak.budget.application.AuthorizeBudgetAccessService;
import ec.gob.sumak.budget.application.CloseFiscalYearService;
import ec.gob.sumak.budget.application.CommandResult;
import ec.gob.sumak.budget.application.CreateBudgetVersionService;
import ec.gob.sumak.budget.application.CreateFiscalYearService;
import ec.gob.sumak.budget.application.PublishBudgetVersionService;
import ec.gob.sumak.budget.application.PublishedBudgetsQueryService;
import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.PublishedBudget;
import ec.gob.sumak.budget.domain.BudgetAmounts;
import ec.gob.sumak.budget.domain.FundingKind;
import ec.gob.sumak.contracts.budget.v1.AddBudgetLineRequest;
import ec.gob.sumak.contracts.budget.v1.AddBudgetProgramRequest;
import ec.gob.sumak.contracts.budget.v1.AddFundingSourceRequest;
import ec.gob.sumak.contracts.budget.v1.BudgetServiceGrpc;
import ec.gob.sumak.contracts.budget.v1.CloseFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.CommandResponse;
import ec.gob.sumak.contracts.budget.v1.CreateBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.CreateFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.PublishBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsResponse;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.support.BearerTokenInterceptor;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.budget.v1.BudgetService}. Every call is authorized here with the
 * caller's access token, whatever a gateway or BFF already checked.
 */
public final class BudgetGrpcService extends BudgetServiceGrpc.BudgetServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(BudgetGrpcService.class);
  private static final String SERVICE = "sumak.budget.v1.BudgetService";

  private final AuthorizeBudgetAccessService access;
  private final CreateFiscalYearService createYear;
  private final CreateBudgetVersionService createVersion;
  private final AddFundingSourceService addSource;
  private final AddBudgetProgramService addProgram;
  private final AddBudgetLineService addLine;
  private final PublishBudgetVersionService publish;
  private final CloseFiscalYearService close;
  private final PublishedBudgetsQueryService budgets;
  private final BudgetTelemetry telemetry;

  public BudgetGrpcService(
      AuthorizeBudgetAccessService access,
      CreateFiscalYearService createYear,
      CreateBudgetVersionService createVersion,
      AddFundingSourceService addSource,
      AddBudgetProgramService addProgram,
      AddBudgetLineService addLine,
      PublishBudgetVersionService publish,
      CloseFiscalYearService close,
      PublishedBudgetsQueryService budgets,
      BudgetTelemetry telemetry) {
    this.access = access;
    this.createYear = createYear;
    this.createVersion = createVersion;
    this.addSource = addSource;
    this.addProgram = addProgram;
    this.addLine = addLine;
    this.publish = publish;
    this.close = close;
    this.budgets = budgets;
    this.telemetry = telemetry;
  }

  @Override
  public void createFiscalYear(
      CreateFiscalYearRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "CreateFiscalYear",
        observer,
        () ->
            write(
                caller ->
                    createYear.execute(
                        new CreateFiscalYearService.Command(
                            request.getYear(), uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void createBudgetVersion(
      CreateBudgetVersionRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "CreateBudgetVersion",
        observer,
        () ->
            write(
                caller ->
                    createVersion.execute(
                        new CreateBudgetVersionService.Command(
                            uuid(request.getFiscalYearRef()), uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void addFundingSource(
      AddFundingSourceRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "AddFundingSource",
        observer,
        () ->
            write(
                caller ->
                    addSource.execute(
                        new AddFundingSourceService.Command(
                            uuid(request.getFiscalYearRef()),
                            request.getCode(),
                            request.getName(),
                            kind(request.getKind()),
                            amount(request.getEstimatedAmount()),
                            uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void addBudgetProgram(
      AddBudgetProgramRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "AddBudgetProgram",
        observer,
        () ->
            write(
                caller ->
                    addProgram.execute(
                        new AddBudgetProgramService.Command(
                            uuid(request.getFiscalYearRef()),
                            request.getCode(),
                            request.getName(),
                            request.getDescription(),
                            optionalUuid(request.getParishRef()),
                            uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void addBudgetLine(
      AddBudgetLineRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "AddBudgetLine",
        observer,
        () ->
            write(
                caller ->
                    addLine.execute(
                        new AddBudgetLineService.Command(
                            uuid(request.getBudgetVersionRef()),
                            uuid(request.getProgramRef()),
                            uuid(request.getClassifierItemRef()),
                            uuid(request.getFundingSourceRef()),
                            new BudgetAmounts(
                                amount(request.getInitialAmount()),
                                amount(request.getCodifiedAmount()),
                                amount(request.getCommittedAmount()),
                                amount(request.getAccruedAmount()),
                                amount(request.getPaidAmount())),
                            uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void publishBudgetVersion(
      PublishBudgetVersionRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "PublishBudgetVersion",
        observer,
        () ->
            write(
                caller ->
                    publish.execute(
                        new PublishBudgetVersionService.Command(
                            uuid(request.getBudgetVersionRef()),
                            request.getExpectedVersion(),
                            uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void closeFiscalYear(
      CloseFiscalYearRequest request, StreamObserver<CommandResponse> observer) {
    handle(
        "CloseFiscalYear",
        observer,
        () ->
            write(
                caller ->
                    close.execute(
                        new CloseFiscalYearService.Command(
                            uuid(request.getFiscalYearRef()),
                            request.getExpectedVersion(),
                            uuid(request.getCommandId())),
                        caller)));
  }

  @Override
  public void publishedBudgets(
      PublishedBudgetsRequest request, StreamObserver<PublishedBudgetsResponse> observer) {
    handle(
        "PublishedBudgets",
        observer,
        () -> {
          access.requireRead(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var page = budgets.page(request.getYear(), request.getFirst(), request.getAfter());
          return PublishedBudgetsResponse.newBuilder()
              .addAllItems(page.items().stream().map(BudgetGrpcService::card).toList())
              .setNextCursor(page.nextCursor())
              .build();
        });
  }

  /** Authorizes first, so an anonymous caller learns nothing about the request validation. */
  private CommandResponse write(Function<Caller, CommandResult> command) {
    var caller = access.requireWriter(BearerTokenInterceptor.ACCESS_TOKEN.get());
    return response(command.apply(caller));
  }

  private static CommandResponse response(CommandResult result) {
    return CommandResponse.newBuilder()
        .setResourceRef(result.resourceRef().toString())
        .setVersion(result.version())
        .setSequence(result.sequence())
        .build();
  }

  private static ec.gob.sumak.contracts.budget.v1.PublishedBudget card(PublishedBudget budget) {
    return ec.gob.sumak.contracts.budget.v1.PublishedBudget.newBuilder()
        .setBudgetVersionRef(budget.budgetVersionRef().toString())
        .setYear(budget.year())
        .setPublicationVersion(budget.publicationVersion())
        .setPublishedAt(
            Timestamp.newBuilder()
                .setSeconds(budget.publishedAt().getEpochSecond())
                .setNanos(budget.publishedAt().getNano()))
        .setTotalCodified(budget.totalCodified().toPlainString())
        .setTotalCommitted(budget.totalCommitted().toPlainString())
        .setTotalAccrued(budget.totalAccrued().toPlainString())
        .setLineCount(budget.lineCount())
        .build();
  }

  private static FundingKind kind(ec.gob.sumak.contracts.budget.v1.FundingKind kind) {
    return switch (kind) {
      case FUNDING_KIND_TAX -> FundingKind.TAX;
      case FUNDING_KIND_NON_TAX -> FundingKind.NON_TAX;
      case FUNDING_KIND_TRANSFER -> FundingKind.TRANSFER;
      case FUNDING_KIND_OTHER -> FundingKind.OTHER;
      default -> throw new IllegalArgumentException("funding kind is required");
    };
  }

  /** Decimal text only; an empty or malformed value is a bad request. */
  private static BigDecimal amount(String value) {
    return new BigDecimal(value);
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
            BudgetTelemetry.fail(span, failure);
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
