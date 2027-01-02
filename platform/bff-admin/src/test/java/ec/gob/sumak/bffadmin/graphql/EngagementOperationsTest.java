package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.LocalizedText;
import ec.gob.sumak.contracts.engagement.v1.NewsBlockContent;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsContent;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;

/** News operations: citizen reads, admin gate, service token, mapping and limits. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class EngagementOperationsTest extends ComponentTest {
  private static final String REF = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
  private static final String ARTICLE =
      "newsId status content { tag { es ki } icon title { es ki } excerpt { es ki } "
          + "author { es ki } blocks { kind text { es ki } } } publishedAt updatedAt rowVersion";
  private static final String LIST =
      "query($size: Int!, $token: String) { news(pageSize: $size, pageToken: $token) "
          + "{ items { "
          + ARTICLE
          + " } nextPageToken } }";
  private static final String GET = "query($id: ID!) { newsArticle(id: $id) { " + ARTICLE + " } }";
  private static final String MANAGED =
      "query($status: NewsStatus, $size: Int!) { managedNews(status: $status, pageSize: $size) "
          + "{ items { newsId status } nextPageToken } }";
  private static final String CREATE =
      "mutation($input: CreateNewsInput!) { createNews(input: $input) { newsId status rowVersion } }";
  private static final String PUBLISH =
      "mutation($input: NewsCommandInput!) { publishNews(input: $input) { newsId status rowVersion } }";

  private static LocalizedText text(String es, String ki) {
    return LocalizedText.newBuilder().setEs(es).setKi(ki).build();
  }

  private static NewsView.Builder article(String status) {
    return NewsView.newBuilder()
        .setNewsId(REF)
        .setStatus(status)
        .setContent(
            NewsContent.newBuilder()
                .setTag(text("OBRAS PÚBLICAS", "LLAKTA RURAYKUNA"))
                .setIcon("drop")
                .setTitle(text("Nueva red de agua", ""))
                .setExcerpt(text("Resumen", ""))
                .setAuthor(text("Dirección de Comunicación", "Willachik Wasi"))
                .addBlocks(
                    NewsBlockContent.newBuilder().setKind("paragraph").setText(text("Texto", "")))
                .addBlocks(
                    NewsBlockContent.newBuilder().setKind("quote").setText(text("Cita", ""))))
        .setPublishedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
        .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_767_225_700L))
        .setRowVersion(2);
  }

  private static MyAdminIdentityResponse citizen() {
    return MyAdminIdentityResponse.newBuilder()
        .setAccountRef(Operations.ACCOUNT)
        .addRoles(
            RoleAssignment.newBuilder()
                .setRole(InstitutionalRole.INSTITUTIONAL_ROLE_CITIZEN)
                .setScope("GLOBAL"))
        .build();
  }

  private static Map<String, Object> publishInput() {
    return Map.of(
        "input", Map.of("commandId", Operations.COMMAND, "newsId", REF, "expectedVersion", 2));
  }

  private static Map<String, Object> createInput(String kind) {
    return Map.of(
        "input",
        Map.of(
            "commandId",
            Operations.COMMAND,
            "content",
            Map.of(
                "tag", Map.of("es", "SALUD", "ki", "ALLICHIY"),
                "icon", "pulse",
                "title", Map.of("es", "Vacunación"),
                "excerpt", Map.of("es", "Resumen"),
                "author", Map.of("es", "Dirección"),
                "blocks",
                    List.of(
                        Map.of("kind", kind, "text", Map.of("es", "Cuerpo", "ki", "Ki")),
                        Map.of("kind", "BULLET", "text", Map.of("es", "Punto"))))));
  }

  @Test
  void aCitizenReadsPublishedNewsWithEveryMobileFieldAndNoRoleCheck() {
    ENGAGEMENT.respond(
        ListNewsResponse.newBuilder()
            .addItems(article("PUBLISHED"))
            .setNextPageToken("20")
            .build());

    var response = client.post(ISSUER.accessToken(), LIST, Map.of("size", 20));

    assertThat(response.errors()).isEmpty();
    var text = response.data().get("news").toString();
    assertThat(text)
        .contains("OBRAS PÚBLICAS", "LLAKTA RURAYKUNA", "icon=drop", "Nueva red de agua")
        .contains("kind=PARAGRAPH", "kind=QUOTE", "Willachik Wasi", "nextPageToken=20")
        .contains("publishedAt=2026-")
        .contains("ki=null");
    var call = ENGAGEMENT.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + ENGAGEMENT_TOKEN);
    assertThat(call.request()).isInstanceOf(ListPublishedNewsRequest.class);
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aCitizenReadsOneArticleThroughThePublishedRpc() {
    ENGAGEMENT.respond(article("PUBLISHED").build());

    var response = client.post(ISSUER.accessToken(), GET, Map.of("id", REF));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("newsArticle").toString()).contains("Nueva red de agua");
    assertThat(ENGAGEMENT.calls().get(0).request().getClass().getSimpleName())
        .isEqualTo("GetNewsRequest");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void theManagedListNeedsTheAdministrationRole() {
    IDENTITY.respond(citizen());
    ENGAGEMENT.respond(ListNewsResponse.newBuilder().addItems(article("DRAFT")).build());

    var denied = client.post(ISSUER.accessToken(), MANAGED, Map.of("size", 10));

    assertThat(denied.errors().toString()).contains("FORBIDDEN");
    assertThat(ENGAGEMENT.calls()).isEmpty();

    IDENTITY.respond(Operations.me(1));
    var allowed = client.post(ISSUER.accessToken(), MANAGED, Map.of("status", "DRAFT", "size", 10));
    assertThat(allowed.errors()).isEmpty();
    assertThat(allowed.data().get("managedNews").toString()).contains("status=DRAFT");
    assertThat(((ListNewsRequest) ENGAGEMENT.calls().get(0).request()).getStatus())
        .isEqualTo("DRAFT");
  }

  @Test
  void mutationsNeedTheAdministrationRoleAndNeverReachTheBackendWithout() {
    IDENTITY.respond(citizen());

    var response = client.post(ISSUER.accessToken(), PUBLISH, publishInput());

    assertThat(response.errors().toString()).contains("FORBIDDEN");
    assertThat(ENGAGEMENT.calls()).isEmpty();
  }

  @Test
  void anAdministratorPublishesWithItsCommandIdAndVersion() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.respond(
        NewsCommandResponse.newBuilder()
            .setNewsId(REF)
            .setStatus("PUBLISHED")
            .setRowVersion(3)
            .build());

    var response = client.post(ISSUER.accessToken(), PUBLISH, publishInput());

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("publishNews").toString())
        .contains("status=PUBLISHED", "rowVersion=3");
    var request = (PublishNewsRequest) ENGAGEMENT.calls().get(0).request();
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getExpectedVersion()).isEqualTo(2);
    assertThat(ENGAGEMENT.calls().get(0).authorization()).isEqualTo("Bearer " + ENGAGEMENT_TOKEN);
  }

  @Test
  void createMapsEveryFieldAndTheBlockKindsToTheWireNames() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.respond(
        NewsCommandResponse.newBuilder()
            .setNewsId(REF)
            .setStatus("DRAFT")
            .setRowVersion(1)
            .build());

    var response = client.post(ISSUER.accessToken(), CREATE, createInput("HEADING"));

    assertThat(response.errors()).isEmpty();
    var request = (CreateNewsRequest) ENGAGEMENT.calls().get(0).request();
    var content = request.getContent();
    assertThat(content.getTag().getKi()).isEqualTo("ALLICHIY");
    assertThat(content.getIcon()).isEqualTo("pulse");
    assertThat(content.getTitle().getKi()).isEmpty();
    assertThat(content.getBlocksList())
        .extracting(NewsBlockContent::getKind)
        .containsExactly("heading", "bullet");
    assertThat(content.getBlocks(0).getText().getKi()).isEqualTo("Ki");
  }

  @Test
  void malformedArgumentsNeverReachTheBackend() {
    IDENTITY.respond(Operations.me(1));
    Map<String, Object> badVersion =
        Map.of(
            "input", Map.of("commandId", Operations.COMMAND, "newsId", REF, "expectedVersion", 0));
    Map<String, Object> badId =
        Map.of("input", Map.of("commandId", "nope", "newsId", REF, "expectedVersion", 1));

    assertThat(client.post(ISSUER.accessToken(), PUBLISH, badVersion).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(ISSUER.accessToken(), PUBLISH, badId).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(ISSUER.accessToken(), GET, Map.of("id", "nope")).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(ISSUER.accessToken(), LIST, Map.of("size", 51)).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(ENGAGEMENT.calls()).isEmpty();
  }

  @Test
  void anonymousCallersNeverReachTheBackend() {
    var read = client.post(null, LIST, Map.of("size", 10));
    var write = client.post(null, PUBLISH, publishInput());

    assertThat(read.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(write.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(ENGAGEMENT.calls()).isEmpty();
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aBackendRejectionIsMappedWithoutLeakingItsDetail() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.fail(Status.FAILED_PRECONDITION);

    var response = client.post(ISSUER.accessToken(), PUBLISH, publishInput());

    assertThat(response.errors().toString())
        .contains("PRECONDITION_FAILED")
        .doesNotContain("secret-backend-detail");
  }
}
