package ec.gob.sumak.engagement.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc;
import ec.gob.sumak.contracts.engagement.v1.GetNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.LocalizedText;
import ec.gob.sumak.contracts.engagement.v1.NewsBlockContent;
import ec.gob.sumak.contracts.engagement.v1.NewsContent;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateNewsRequest;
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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of the news RPCs (in-process, in-memory ports, synthetic values). */
class EngagementGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";
  private final InMemoryStores stores = new InMemoryStores();
  private EngagementGrpcServer server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() {
    otel = new TestTelemetry();
    var creation =
        new CreateNewsService(
            stores.repository, stores.idempotency, stores.unitOfWork, Clock.systemUTC());
    var management =
        new ManageNewsService(
            stores.repository,
            stores.idempotency,
            stores.unitOfWork,
            stores.outbox,
            Clock.systemUTC());
    var name = "engagement-" + UUID.randomUUID();
    server =
        new EngagementGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new EngagementGrpcService(
                creation,
                management,
                new NewsQueryService(stores.catalog),
                MeetingGrpcFixtures.services(stores, Clock.systemUTC()),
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

  private static NewsContent.Builder content(String title) {
    return NewsContent.newBuilder()
        .setTag(text("OBRAS", "LLAKTA"))
        .setIcon("drop")
        .setTitle(text(title, ""))
        .setExcerpt(text("Resumen", ""))
        .setAuthor(text("Direccion", ""))
        .addBlocks(NewsBlockContent.newBuilder().setKind("paragraph").setText(text("Texto", "")))
        .addBlocks(NewsBlockContent.newBuilder().setKind("bullet").setText(text("Punto", "Ki")));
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
        .createNews(
            CreateNewsRequest.newBuilder()
                .setCommandId(UUID.randomUUID().toString())
                .setContent(content(title))
                .build())
        .getNewsId();
  }

  @Test
  void createsADraftAndReadsItBackWithItsBlocksInOrder() {
    var id = createDraft("Agua potable");
    var view = stub(TOKEN).getNews(GetNewsRequest.newBuilder().setNewsId(id).build());
    assertThat(view.getStatus()).isEqualTo("DRAFT");
    assertThat(view.getRowVersion()).isEqualTo(1L);
    assertThat(view.hasPublishedAt()).isFalse();
    assertThat(view.getContent().getTitle().getEs()).isEqualTo("Agua potable");
    assertThat(view.getContent().getBlocksList())
        .extracting(NewsBlockContent::getKind)
        .containsExactly("paragraph", "bullet");
  }

  @Test
  void replayReturnsTheSameArticleAndOtherContentIsFailedPrecondition() {
    var command = UUID.randomUUID().toString();
    var request =
        CreateNewsRequest.newBuilder().setCommandId(command).setContent(content("A")).build();
    var first = stub(TOKEN).createNews(request);
    assertThat(stub(TOKEN).createNews(request).getNewsId()).isEqualTo(first.getNewsId());
    var changed = request.toBuilder().setContent(content("B")).build();
    assertFailure(
        () -> stub(TOKEN).createNews(changed), Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
  }

  @Test
  void structurallyInvalidInputIsInvalidArgument() {
    var id = UUID.randomUUID().toString();
    var invalid =
        java.util.List.of(
            CreateNewsRequest.newBuilder().setCommandId("x").setContent(content("A")).build(),
            CreateNewsRequest.newBuilder().setCommandId(id).setContent(content(" ")).build(),
            CreateNewsRequest.newBuilder()
                .setCommandId(id)
                .setContent(content("A").setIcon("Bad Icon"))
                .build(),
            CreateNewsRequest.newBuilder()
                .setCommandId(id)
                .setContent(
                    content("A")
                        .addBlocks(
                            NewsBlockContent.newBuilder().setKind("image").setText(text("x", ""))))
                .build(),
            CreateNewsRequest.getDefaultInstance());
    for (var request : invalid) {
      assertFailure(
          () -> stub(TOKEN).createNews(request), Code.INVALID_ARGUMENT, "INVALID_REQUEST");
    }
    assertThat(stores.articles).isEmpty();
  }

  @Test
  void publishUpdateAndArchiveFollowTheLifecycle() {
    var id = createDraft("T");
    var published =
        stub(TOKEN)
            .publishNews(
                PublishNewsRequest.newBuilder()
                    .setCommandId(UUID.randomUUID().toString())
                    .setNewsId(id)
                    .setExpectedVersion(1)
                    .build());
    assertThat(published.getStatus()).isEqualTo("PUBLISHED");
    var updated =
        stub(TOKEN)
            .updateNews(
                UpdateNewsRequest.newBuilder()
                    .setCommandId(UUID.randomUUID().toString())
                    .setNewsId(id)
                    .setExpectedVersion(published.getRowVersion())
                    .setContent(content("Edited"))
                    .build());
    var archived =
        stub(TOKEN)
            .archiveNews(
                ArchiveNewsRequest.newBuilder()
                    .setCommandId(UUID.randomUUID().toString())
                    .setNewsId(id)
                    .setExpectedVersion(updated.getRowVersion())
                    .build());
    assertThat(archived.getStatus()).isEqualTo("ARCHIVED");
    assertFailure(
        () ->
            stub(TOKEN)
                .updateNews(
                    UpdateNewsRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setNewsId(id)
                        .setExpectedVersion(archived.getRowVersion())
                        .setContent(content("Late"))
                        .build()),
        Code.FAILED_PRECONDITION,
        "NEWS_NOT_EDITABLE");
  }

  @Test
  void aStaleVersionIsAborted() {
    var id = createDraft("T");
    assertFailure(
        () ->
            stub(TOKEN)
                .publishNews(
                    PublishNewsRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setNewsId(id)
                        .setExpectedVersion(7)
                        .build()),
        Code.ABORTED,
        "VERSION_CONFLICT");
  }

  @Test
  void publishedReadsHideDraftsAndArchivedArticles() {
    var draft = createDraft("Draft");
    var live = createDraft("Live");
    stub(TOKEN)
        .publishNews(
            PublishNewsRequest.newBuilder()
                .setCommandId(UUID.randomUUID().toString())
                .setNewsId(live)
                .setExpectedVersion(1)
                .build());
    var citizen =
        stub(TOKEN)
            .listPublishedNews(ListPublishedNewsRequest.newBuilder().setPageSize(10).build());
    assertThat(citizen.getItemsList()).extracting(v -> v.getNewsId()).containsExactly(live);
    assertFailure(
        () -> stub(TOKEN).getPublishedNews(GetNewsRequest.newBuilder().setNewsId(draft).build()),
        Code.NOT_FOUND,
        "NEWS_NOT_FOUND");
    var admin = stub(TOKEN).listNews(ListNewsRequest.newBuilder().setPageSize(10).build());
    assertThat(admin.getItemsCount()).isEqualTo(2);
    var onlyDrafts =
        stub(TOKEN)
            .listNews(ListNewsRequest.newBuilder().setStatus("DRAFT").setPageSize(10).build());
    assertThat(onlyDrafts.getItemsList()).extracting(v -> v.getNewsId()).containsExactly(draft);
    assertFailure(
        () -> stub(TOKEN).listNews(ListNewsRequest.newBuilder().setPageSize(0).build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void storeFailureIsUnavailable() {
    stores.storeDown = true;
    assertFailure(
        () ->
            stub(TOKEN)
                .createNews(
                    CreateNewsRequest.newBuilder()
                        .setCommandId(UUID.randomUUID().toString())
                        .setContent(content("A"))
                        .build()),
        Code.UNAVAILABLE,
        "STORE_UNAVAILABLE");
  }

  @Test
  void missingOrWrongCredentialIsUnauthenticated() {
    var request = ListNewsRequest.newBuilder().setPageSize(1).build();
    assertFailure(() -> stub(null).listNews(request), Code.UNAUTHENTICATED, null);
    assertFailure(() -> stub("wrong").listNews(request), Code.UNAUTHENTICATED, null);
  }
}
