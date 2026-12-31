package ec.gob.sumak.works.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.works.v1.CreateWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.UpdateWorkProgressRequest;
import ec.gob.sumak.contracts.works.v1.UpdateWorkRequest;
import ec.gob.sumak.contracts.works.v1.WorkChangeResponse;
import ec.gob.sumak.contracts.works.v1.WorkInput;
import ec.gob.sumak.contracts.works.v1.PublishWorkResponse;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherResponse;
import ec.gob.sumak.contracts.works.v1.WorkCard;
import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksResponse;
import ec.gob.sumak.contracts.works.v1.WorksServiceGrpc;
import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.GrpcCalls;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.application.AuthorizeWorksAccessService;
import ec.gob.sumak.works.application.ManageWorkCommands;
import ec.gob.sumak.works.application.ManageWorkService;
import ec.gob.sumak.works.application.PublicationResult;
import ec.gob.sumak.works.application.WorkSpec;
import ec.gob.sumak.works.domain.WorkProfile;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import ec.gob.sumak.works.application.PublishWorkCommand;
import ec.gob.sumak.works.application.PublishWorkService;
import ec.gob.sumak.works.application.PublishedWorksQueryService;
import ec.gob.sumak.works.application.RegisterPaymentVoucherCommand;
import ec.gob.sumak.works.application.RegisterPaymentVoucherService;
import ec.gob.sumak.works.domain.Work;
import io.grpc.stub.StreamObserver;
import java.math.BigDecimal;
import java.util.UUID;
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
  private final ManageWorkService management;
  private final GrpcCalls calls;

  public WorksGrpcService(
      AuthorizeWorksAccessService access,
      PublishWorkService publication,
      PublishedWorksQueryService works,
      RegisterPaymentVoucherService vouchers,
      ManageWorkService management,
      WorksTelemetry telemetry) {
    this.access = access;
    this.publication = publication;
    this.works = works;
    this.vouchers = vouchers;
    this.management = management;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
  }

  @Override
  public void publishWork(
      PublishWorkRequest request, StreamObserver<PublishWorkResponse> observer) {
    calls.handle(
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
    calls.handle(
        "Works",
        observer,
        () -> {
          access.requireRead(BearerTokenInterceptor.ACCESS_TOKEN.get());
          return page(request);
        });
  }

  @Override
  public void publicWorks(WorksRequest request, StreamObserver<WorksResponse> observer) {
    calls.handle(
        "PublicWorks",
        observer,
        () -> {
          access.requireAuthenticated(BearerTokenInterceptor.ACCESS_TOKEN.get());
          return page(request);
        });
  }

  private WorksResponse page(WorksRequest request) {
    var page =
        works.page(optionalUuid(request.getParishRef()), request.getFirst(), request.getAfter());
    return WorksResponse.newBuilder()
        .addAllItems(page.items().stream().map(WorksGrpcService::card).toList())
        .setNextCursor(page.nextCursor())
        .build();
  }

  @Override
  public void createWork(CreateWorkRequest request, StreamObserver<WorkChangeResponse> observer) {
    calls.handle(
        "CreateWork",
        observer,
        () -> {
          var caller = access.requirePublisher(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new ManageWorkCommands.Create(
                  uuid(request.getCommandId()), spec(request.getWork()));
          return change(management.create(command, caller));
        });
  }

  @Override
  public void updateWork(UpdateWorkRequest request, StreamObserver<WorkChangeResponse> observer) {
    calls.handle(
        "UpdateWork",
        observer,
        () -> {
          var caller = access.requirePublisher(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new ManageWorkCommands.Update(
                  uuid(request.getCommandId()),
                  uuid(request.getWorkRef()),
                  request.getExpectedVersion(),
                  spec(request.getWork()));
          return change(management.update(command, caller));
        });
  }

  @Override
  public void updateWorkProgress(
      UpdateWorkProgressRequest request, StreamObserver<WorkChangeResponse> observer) {
    calls.handle(
        "UpdateWorkProgress",
        observer,
        () -> {
          var caller = access.requirePublisher(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new ManageWorkCommands.Progress(
                  uuid(request.getCommandId()),
                  uuid(request.getWorkRef()),
                  request.getExpectedVersion(),
                  percent(request.getPhysicalProgress()),
                  percent(request.getFinancialProgress()),
                  request.getPhase());
          return change(management.updateProgress(command, caller));
        });
  }

  private static WorkChangeResponse change(PublicationResult result) {
    return WorkChangeResponse.newBuilder()
        .setWorkRef(result.workRef().toString())
        .setPublicationVersion(result.publicationVersion())
        .setVersion(result.version())
        .build();
  }

  private static BigDecimal percent(double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("progress is not a number");
    }
    return BigDecimal.valueOf(value).setScale(2, java.math.RoundingMode.HALF_UP);
  }

  private static WorkSpec spec(WorkInput in) {
    try {
      var profile =
          new WorkProfile(
              in.getCup(),
              in.getDescription(),
              blankToNull(in.getTitleKi()),
              blankToNull(in.getDescriptionKi()),
              uuid(in.getProgramRef()),
              uuid(in.getBudgetLineRef()),
              optionalUuid(in.getSectorRef()),
              in.getSectorName(),
              blankToNull(in.getSectorNameKi()),
              in.getCategoryName(),
              blankToNull(in.getCategoryNameKi()),
              in.getWorkType(),
              in.getFiscalYear(),
              LocalDate.parse(in.getPlannedStart()),
              LocalDate.parse(in.getPlannedEnd()),
              amount(in.getPlannedAmount()),
              BigDecimal.ZERO,
              BigDecimal.ZERO,
              in.getSupervisorName(),
              in.getPhase(),
              in.getCarryover());
      return new WorkSpec(
          in.getTitle(), blankToNull(in.getTitleKi()), uuid(in.getParishRef()), profile);
    } catch (DateTimeParseException invalid) {
      throw new IllegalArgumentException("date is not ISO yyyy-MM-dd", invalid);
    }
  }

  private static String blankToNull(String value) {
    return value.isBlank() ? null : value;
  }

  @Override
  public void registerPaymentVoucher(
      RegisterPaymentVoucherRequest request,
      StreamObserver<RegisterPaymentVoucherResponse> observer) {
    calls.handle(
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
    card.setStatus(work.status().name()).setVersion(work.version());
    var p = work.profile();
    if (p != null) {
      card.setCup(p.cup())
          .setDescription(p.description())
          .setTitleKi(nullToEmpty(p.titleKi()))
          .setDescriptionKi(nullToEmpty(p.descriptionKi()))
          .setProgramRef(p.programRef().toString())
          .setBudgetLineRef(p.budgetLineRef().toString())
          .setSectorName(p.sectorName())
          .setSectorNameKi(nullToEmpty(p.sectorNameKi()))
          .setCategoryName(p.categoryName())
          .setCategoryNameKi(nullToEmpty(p.categoryNameKi()))
          .setWorkType(p.workType())
          .setFiscalYear(p.fiscalYear())
          .setPlannedStart(p.plannedStart().toString())
          .setPlannedEnd(p.plannedEnd().toString())
          .setPlannedAmount(p.plannedAmount().toPlainString())
          .setRemainingAmount(p.remainingAmount().toPlainString())
          .setPhysicalProgress(p.physicalProgress().doubleValue())
          .setFinancialProgress(p.financialProgress().doubleValue())
          .setSupervisorName(p.supervisorName())
          .setPhase(p.phase())
          .setCarryover(p.carryover())
          .setTermMonths(p.termMonths());
    }
    return card.build();
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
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
}
