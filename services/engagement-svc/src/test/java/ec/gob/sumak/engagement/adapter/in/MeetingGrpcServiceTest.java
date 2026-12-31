package ec.gob.sumak.engagement.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.engagement.v1.ActaBlockContent;
import ec.gob.sumak.contracts.engagement.v1.ActaContent;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc;
import ec.gob.sumak.contracts.engagement.v1.GetMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.GetPublishedMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.LocalizedText;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingContent;
import ec.gob.sumak.contracts.engagement.v1.SetMeetingActaRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateMeetingRequest;
import ec.gob.sumak.engagement.adapter.TestTelemetry;
import ec.gob.sumak.engagement.application.CreateNewsService;
import ec.gob.sumak.engagement.application.InMemoryStores;
import ec.gob.sumak.engagement.application.ManageNewsService;
import ec.gob.sumak.engagement.application.NewsQueryService;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of the meeting RPCs (in-process, in-memory ports, synthetic values). */
class MeetingGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";
  private static final String CITIZEN = "11111111-1111-4111-8111-111111111111";
  private static final String OTHER = "22222222-2222-4222-8222-222222222222";
  private final InMemoryStores stores = new InMemoryStores();
  private EngagementGrpcServer server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() {
    otel = new TestTelemetry();
    var clock = Clock.systemUTC();
    var name = "engagement-meetings-" + UUID.randomUUID();
    server =
        new EngagementGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new EngagementGrpcService(
                new CreateNewsService(
                    stores.repository, stores.idempotency, stores.unitOfWork, clock),
                new ManageNewsService(
                    stores.repository, stores.idempotency, stores.unitOfWork, stores.outbox, clock),
                new NewsQueryService(stores.catalog),
                MeetingGrpcFixtures.services(stores, clock),
                otel.telemetry),
            new EngagementCredentialInterceptor(TOKEN),
            Duration.ofSeconds(1));
    server.start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.stop();
    otel.close();
  }

  private EngagementServiceGrpc.EngagementServiceBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(
          Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    }
    return EngagementServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static LocalizedText text(String es, String ki) {
    return LocalizedText.newBuilder().setEs(es).setKi(ki).build();
  }

  private static MeetingContent.Builder content(String title, long inSeconds, boolean urgent) {
    var at = Instant.now().plusSeconds(inSeconds);
    return MeetingContent.newBuilder()
        .setTag(text("PROXIMA", ""))
        .setTitle(text(title, "Ki"))
        .setLocation(text("Casa Comunal", ""))
        .setScheduledAt(Timestamp.newBuilder().setSeconds(at.getEpochSecond()))
        .setUrgent(urgent);
  }

  private static String reason(StatusRuntimeException failure) {
    return StatusProto.fromThrowable(failure).getDetailsList().stream()
        .filter(d -> d.is(ErrorInfo.class))
        .map(
            d -> {
              try {
                return d.unpack(ErrorInfo.class).getReason();
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
            })
        .findFirst()
        .orElse("");
  }

  private static void assertFailure(Runnable call, Code code, String reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> {
              assertThat(e.getStatus().getCode()).isEqualTo(code);
              if (reason != null) {
                assertThat(reason(e)).isEqualTo(reason);
              }
            });
  }

  private String createDraft(String title) {
    return stub(TOKEN)
        .createMeeting(
            CreateMeetingRequest.newBuilder()
                .setCommandId(UUID.randomUUID().toString())
                .setContent(content(title, 3600, true))
                .build())
        .getMeetingId();
  }

  private static MeetingCommandRequest command(String id, long version) {
    return MeetingCommandRequest.newBuilder()
        .setCommandId(UUID.randomUUID().toString())
        .setMeetingId(id)
        .setExpectedVersion(version)
        .build();
  }

  private String createPublished(String title) {
    var id = createDraft(title);
    stub(TOKEN).publishMeeting(command(id, 1));
    return id;
  }

  @Test
  void createsADraftAndReadsItBack() {
    var id = createDraft("Asamblea");
    var view = stub(TOKEN).getMeeting(GetMeetingRequest.newBuilder().setMeetingId(id).build());
    assertThat(view.getStatus()).isEqualTo("DRAFT");
    assertThat(view.getRowVersion()).isEqualTo(1L);
    assertThat(view.getContent().getTitle().getEs()).isEqualTo("Asamblea");
    assertThat(view.getContent().getTitle().getKi()).isEqualTo("Ki");
    assertThat(view.getContent().getUrgent()).isTrue();
    assertThat(view.hasPublishedAt()).isFalse();
    assertThat(view.hasActa()).isFalse();
    assertThat(view.getAttendanceCount()).isZero();
  }

  @Test
  void replayReturnsTheSameMeetingAndOtherContentIsFailedPrecondition() {
    var command = UUID.randomUUID().toString();
    var request =
        CreateMeetingRequest.newBuilder()
            .setCommandId(command)
            .setContent(content("A", 60, false))
            .build();
    var first = stub(TOKEN).createMeeting(request);
    assertThat(stub(TOKEN).createMeeting(request).getMeetingId()).isEqualTo(first.getMeetingId());
    assertFailure(
        () ->
            stub(TOKEN)
                .createMeeting(request.toBuilder().setContent(content("B", 60, false)).build()),
        Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT");
  }

  @Test
  void structurallyInvalidInputIsInvalidArgument() {
    var id = UUID.randomUUID().toString();
    var invalid =
        java.util.List.of(
            CreateMeetingRequest.newBuilder()
                .setCommandId("x")
                .setContent(content("A", 1, false))
                .build(),
            CreateMeetingRequest.newBuilder()
                .setCommandId(id)
                .setContent(content(" ", 1, false))
                .build(),
            CreateMeetingRequest.newBuilder()
                .setCommandId(id)
                .setContent(content("A", 1, false).clearScheduledAt())
                .build(),
            CreateMeetingRequest.getDefaultInstance());
    for (var request : invalid) {
      assertFailure(
          () -> stub(TOKEN).createMeeting(request), Code.INVALID_ARGUMENT, "INVALID_REQUEST");
    }
    assertThat(stores.meetings).isEmpty();
  }

  @Test
  void publishUpdateAndCancelFollowTheLifecycle() {
    var id = createDraft("T");
    var published = stub(TOKEN).publishMeeting(command(id, 1));
    assertThat(published.getStatus()).isEqualTo("PUBLISHED");
    var updated =
        stub(TOKEN)
            .updateMeeting(
                UpdateMeetingRequest.newBuilder()
                    .setCommandId(UUID.randomUUID().toString())
                    .setMeetingId(id)
                    .setExpectedVersion(published.getRowVersion())
                    .setContent(content("Edited", 7200, false))
                    .build());
    var cancelled = stub(TOKEN).cancelMeeting(command(id, updated.getRowVersion()));
    assertThat(cancelled.getStatus()).isEqualTo("CANCELLED");
    assertFailure(
        () -> stub(TOKEN).publishMeeting(command(id, cancelled.getRowVersion())),
        Code.FAILED_PRECONDITION,
        "MEETING_NOT_EDITABLE");
    assertFailure(
        () -> stub(TOKEN).publishMeeting(command(id, 99)), Code.ABORTED, "VERSION_CONFLICT");
  }

  @Test
  void publishingAPublishedMeetingIsNotPublishable() {
    var id = createPublished("T");
    assertFailure(
        () -> stub(TOKEN).publishMeeting(command(id, 2)),
        Code.FAILED_PRECONDITION,
        "MEETING_NOT_PUBLISHABLE");
  }

  @Test
  void theActaIsHiddenFromCitizensUntilPublished() {
    var id = createPublished("T");
    var acta =
        ActaContent.newBuilder()
            .addBlocks(
                ActaBlockContent.newBuilder().setKind("paragraph").setText(text("Acuerdos", "")))
            .setMediaFileId("33333333-3333-4333-8333-333333333333");
    var set =
        stub(TOKEN)
            .setMeetingActa(
                SetMeetingActaRequest.newBuilder()
                    .setCommandId(UUID.randomUUID().toString())
                    .setMeetingId(id)
                    .setExpectedVersion(2)
                    .setActa(acta)
                    .build());
    var admin = stub(TOKEN).getMeeting(GetMeetingRequest.newBuilder().setMeetingId(id).build());
    assertThat(admin.getActa().getBlocksCount()).isEqualTo(1);
    assertThat(admin.getActa().getMediaFileId()).isEqualTo("33333333-3333-4333-8333-333333333333");
    var citizen =
        stub(TOKEN)
            .getPublishedMeeting(
                GetPublishedMeetingRequest.newBuilder()
                    .setMeetingId(id)
                    .setAttendeeRef(CITIZEN)
                    .build());
    assertThat(citizen.hasActa()).isFalse();

    stub(TOKEN).publishMeetingActa(command(id, set.getRowVersion()));
    var shown =
        stub(TOKEN)
            .getPublishedMeeting(
                GetPublishedMeetingRequest.newBuilder()
                    .setMeetingId(id)
                    .setAttendeeRef(CITIZEN)
                    .build());
    assertThat(shown.hasActa()).isTrue();
    assertThat(shown.hasActaPublishedAt()).isTrue();
  }

  @Test
  void anActaWithoutBlocksOrFileOrAnUnpublishableOneIsRejected() {
    var id = createPublished("T");
    assertFailure(
        () ->
            stub(TOKEN)
                .setMeetingActa(
                    SetMeetingActaRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setMeetingId(id)
                        .setExpectedVersion(2)
                        .setActa(ActaContent.getDefaultInstance())
                        .build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertFailure(
        () -> stub(TOKEN).publishMeetingActa(command(id, 2)),
        Code.FAILED_PRECONDITION,
        "ACTA_NOT_PUBLISHABLE");
  }

  @Test
  void publishedReadsHideDraftsAndCancelledAndOrderUpcomingFirst() {
    var draft = createDraft("Draft");
    var later = createPublished("Later");
    var cancelled = createPublished("Cancelled");
    stub(TOKEN).cancelMeeting(command(cancelled, 2));
    var citizen =
        stub(TOKEN)
            .listPublishedMeetings(
                ListPublishedMeetingsRequest.newBuilder()
                    .setPageSize(10)
                    .setAttendeeRef(CITIZEN)
                    .build());
    assertThat(citizen.getItemsList()).extracting(v -> v.getMeetingId()).containsExactly(later);
    assertFailure(
        () ->
            stub(TOKEN)
                .getPublishedMeeting(
                    GetPublishedMeetingRequest.newBuilder()
                        .setMeetingId(draft)
                        .setAttendeeRef(CITIZEN)
                        .build()),
        Code.NOT_FOUND,
        "MEETING_NOT_FOUND");
    assertThat(
            stub(TOKEN)
                .listMeetings(ListMeetingsRequest.newBuilder().setPageSize(10).build())
                .getItemsCount())
        .isEqualTo(3);
    assertThat(
            stub(TOKEN)
                .listMeetings(
                    ListMeetingsRequest.newBuilder().setStatus("DRAFT").setPageSize(10).build())
                .getItemsList())
        .extracting(v -> v.getMeetingId())
        .containsExactly(draft);
    assertFailure(
        () -> stub(TOKEN).listMeetings(ListMeetingsRequest.newBuilder().setPageSize(0).build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertFailure(
        () ->
            stub(TOKEN)
                .listPublishedMeetings(
                    ListPublishedMeetingsRequest.newBuilder()
                        .setPageSize(5)
                        .setAttendeeRef("nope")
                        .build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void confirmingAttendanceIsIdempotentAndMarksOnlyThatCitizen() {
    var id = createPublished("T");
    var request =
        ConfirmMeetingAttendanceRequest.newBuilder()
            .setMeetingId(id)
            .setAttendeeRef(CITIZEN)
            .build();
    var first = stub(TOKEN).confirmMeetingAttendance(request);
    var again = stub(TOKEN).confirmMeetingAttendance(request);
    assertThat(first.getAttended()).isTrue();
    assertThat(first.getAttendanceCount()).isEqualTo(1);
    assertThat(again.getAttendanceCount()).isEqualTo(1);
    assertThat(
            stub(TOKEN)
                .confirmMeetingAttendance(request.toBuilder().setAttendeeRef(OTHER).build())
                .getAttendanceCount())
        .isEqualTo(2);
    assertThat(
            stub(TOKEN)
                .getPublishedMeeting(
                    GetPublishedMeetingRequest.newBuilder()
                        .setMeetingId(id)
                        .setAttendeeRef(CITIZEN)
                        .build())
                .getAttended())
        .isTrue();
    assertThat(
            stub(TOKEN)
                .getPublishedMeeting(
                    GetPublishedMeetingRequest.newBuilder()
                        .setMeetingId(id)
                        .setAttendeeRef("44444444-4444-4444-8444-444444444444")
                        .build())
                .getAttended())
        .isFalse();
    assertThat(
            stub(TOKEN)
                .getMeeting(GetMeetingRequest.newBuilder().setMeetingId(id).build())
                .getAttended())
        .isFalse();
  }

  @Test
  void attendanceNeedsAPublishedMeetingAndAValidReference() {
    var draft = createDraft("T");
    assertFailure(
        () ->
            stub(TOKEN)
                .confirmMeetingAttendance(
                    ConfirmMeetingAttendanceRequest.newBuilder()
                        .setMeetingId(draft)
                        .setAttendeeRef(CITIZEN)
                        .build()),
        Code.NOT_FOUND,
        "MEETING_NOT_FOUND");
    assertFailure(
        () ->
            stub(TOKEN)
                .confirmMeetingAttendance(
                    ConfirmMeetingAttendanceRequest.newBuilder()
                        .setMeetingId(draft)
                        .setAttendeeRef("")
                        .build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void storeFailureIsUnavailableAndAMissingCredentialIsUnauthenticated() {
    stores.storeDown = true;
    assertFailure(
        () ->
            stub(TOKEN)
                .createMeeting(
                    CreateMeetingRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setContent(content("A", 60, false))
                        .build()),
        Code.UNAVAILABLE,
        "STORE_UNAVAILABLE");
    var request = ListMeetingsRequest.newBuilder().setPageSize(1).build();
    assertFailure(() -> stub(null).listMeetings(request), Code.UNAUTHENTICATED, null);
    assertFailure(() -> stub("wrong").listMeetings(request), Code.UNAUTHENTICATED, null);
  }
}
