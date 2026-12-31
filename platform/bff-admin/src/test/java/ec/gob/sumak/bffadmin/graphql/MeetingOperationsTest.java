package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.support.LocalIssuer;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.engagement.v1.ActaBlockContent;
import ec.gob.sumak.contracts.engagement.v1.ActaContent;
import ec.gob.sumak.contracts.engagement.v1.AttendanceResponse;
import ec.gob.sumak.contracts.engagement.v1.ConfirmMeetingAttendanceRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateMeetingRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListMeetingsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedMeetingsRequest;
import ec.gob.sumak.contracts.engagement.v1.LocalizedText;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandRequest;
import ec.gob.sumak.contracts.engagement.v1.MeetingCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.MeetingContent;
import ec.gob.sumak.contracts.engagement.v1.MeetingView;
import ec.gob.sumak.contracts.engagement.v1.SetMeetingActaRequest;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;

/** Meeting operations: citizen reads and attendance, admin gate, mapping and limits. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class MeetingOperationsTest extends ComponentTest {
  private static final String REF = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
  private static final String FILE = "ffffffff-ffff-ffff-ffff-ffffffffffff";
  private static final String MEETING =
      "meetingId status content { tag { es ki } title { es ki } location { es ki } scheduledAt "
          + "urgent } acta { blocks { kind text { es ki } } mediaFileId } actaPublishedAt "
          + "publishedAt updatedAt attendanceCount attended rowVersion";
  private static final String LIST =
      "query($size: Int!, $token: String) { meetings(pageSize: $size, pageToken: $token) "
          + "{ items { "
          + MEETING
          + " } nextPageToken } }";
  private static final String GET = "query($id: ID!) { meeting(id: $id) { " + MEETING + " } }";
  private static final String MANAGED =
      "query($status: MeetingStatus, $size: Int!) { managedMeetings(status: $status, pageSize: $size) "
          + "{ items { meetingId status } nextPageToken } }";
  private static final String CREATE =
      "mutation($input: CreateMeetingInput!) { createMeeting(input: $input) { meetingId status rowVersion } }";
  private static final String PUBLISH =
      "mutation($input: MeetingCommandInput!) { publishMeeting(input: $input) { meetingId status rowVersion } }";
  private static final String SET_ACTA =
      "mutation($input: SetMeetingActaInput!) { setMeetingActa(input: $input) { meetingId status rowVersion } }";
  private static final String CONFIRM =
      "mutation($id: ID!) { confirmMeetingAttendance(meetingId: $id) { meetingId attended attendanceCount } }";

  private static String citizenToken() {
    return ISSUER.sign(LocalIssuer.accessClaims().subject(Operations.ACCOUNT));
  }

  private static LocalizedText text(String es, String ki) {
    return LocalizedText.newBuilder().setEs(es).setKi(ki).build();
  }

  private static MeetingView.Builder meeting(String status) {
    return MeetingView.newBuilder()
        .setMeetingId(REF)
        .setStatus(status)
        .setContent(
            MeetingContent.newBuilder()
                .setTag(text("¡URGENTE HOY!", "ÑAWPA KUNAN!"))
                .setTitle(text("Asamblea del Presupuesto Participativo", ""))
                .setLocation(text("Casa Comunal de Tabacundo Centro", ""))
                .setScheduledAt(Timestamp.newBuilder().setSeconds(1_798_000_000L))
                .setUrgent(true))
        .setActa(
            ActaContent.newBuilder()
                .addBlocks(
                    ActaBlockContent.newBuilder().setKind("heading").setText(text("Acuerdos", "")))
                .setMediaFileId(FILE))
        .setActaPublishedAt(Timestamp.newBuilder().setSeconds(1_798_100_000L))
        .setPublishedAt(Timestamp.newBuilder().setSeconds(1_797_900_000L))
        .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_797_950_000L))
        .setAttendanceCount(7)
        .setAttended(true)
        .setRowVersion(3);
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

  private static Map<String, Object> commandInput() {
    return Map.of(
        "input", Map.of("commandId", Operations.COMMAND, "meetingId", REF, "expectedVersion", 2));
  }

  private static Map<String, Object> createInput() {
    return Map.of(
        "input",
        Map.of(
            "commandId",
            Operations.COMMAND,
            "content",
            Map.of(
                "tag", Map.of("es", "Próxima", "ki", "Shamuk"),
                "title", Map.of("es", "Rendición de Cuentas 2026"),
                "location", Map.of("es", "Coliseo de Tupigachi"),
                "scheduledAt", "2026-12-31T21:00:00Z",
                "urgent", false)));
  }

  @Test
  void aCitizenListsPublishedMeetingsWithEveryMobileFieldAndTheirOwnAttendance() {
    ENGAGEMENT.respond(
        ListMeetingsResponse.newBuilder()
            .addItems(meeting("PUBLISHED"))
            .setNextPageToken("20")
            .build());

    var response = client.post(citizenToken(), LIST, Map.of("size", 20));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("meetings").toString())
        .contains("¡URGENTE HOY!", "ÑAWPA KUNAN!", "Asamblea del Presupuesto Participativo")
        .contains("Casa Comunal de Tabacundo Centro", "urgent=true", "attended=true")
        .contains("attendanceCount=7", "kind=HEADING", "mediaFileId=" + FILE)
        .contains("scheduledAt=2026-", "nextPageToken=20", "ki=null");
    var call = ENGAGEMENT.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + ENGAGEMENT_TOKEN);
    var request = (ListPublishedMeetingsRequest) call.request();
    assertThat(request.getAttendeeRef()).isEqualTo(Operations.ACCOUNT);
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aCitizenReadsOneMeetingThroughThePublishedRpc() {
    ENGAGEMENT.respond(meeting("PUBLISHED").build());

    var response = client.post(citizenToken(), GET, Map.of("id", REF));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("meeting").toString()).contains("Casa Comunal");
    assertThat(ENGAGEMENT.calls().get(0).request().getClass().getSimpleName())
        .isEqualTo("GetPublishedMeetingRequest");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aCitizenWhoseSubjectIsNotAnAccountReferenceNeverReachesTheBackend() {
    var response = client.post(ISSUER.accessToken(), LIST, Map.of("size", 20));

    assertThat(response.errors().toString()).contains("VALIDATION_FAILED");
    assertThat(ENGAGEMENT.calls()).isEmpty();
  }

  @Test
  void aCitizenConfirmsAttendanceWithTheirOwnReferenceAndNoRoleCheck() {
    ENGAGEMENT.respond(
        AttendanceResponse.newBuilder()
            .setMeetingId(REF)
            .setAttended(true)
            .setAttendanceCount(8)
            .build());

    var response = client.post(citizenToken(), CONFIRM, Map.of("id", REF));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("confirmMeetingAttendance").toString())
        .contains("attended=true", "attendanceCount=8");
    var request = (ConfirmMeetingAttendanceRequest) ENGAGEMENT.calls().get(0).request();
    assertThat(request.getMeetingId()).isEqualTo(REF);
    assertThat(request.getAttendeeRef()).isEqualTo(Operations.ACCOUNT);
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void theManagedListNeedsTheAdministrationRole() {
    IDENTITY.respond(citizen());
    ENGAGEMENT.respond(ListMeetingsResponse.newBuilder().addItems(meeting("DRAFT")).build());

    var denied = client.post(ISSUER.accessToken(), MANAGED, Map.of("size", 10));

    assertThat(denied.errors().toString()).contains("FORBIDDEN");
    assertThat(ENGAGEMENT.calls()).isEmpty();

    IDENTITY.respond(Operations.me(1));
    var allowed = client.post(ISSUER.accessToken(), MANAGED, Map.of("status", "DRAFT", "size", 10));
    assertThat(allowed.errors()).isEmpty();
    assertThat(allowed.data().get("managedMeetings").toString()).contains("status=DRAFT");
    assertThat(((ListMeetingsRequest) ENGAGEMENT.calls().get(0).request()).getStatus())
        .isEqualTo("DRAFT");
  }

  @Test
  void mutationsNeedTheAdministrationRoleAndNeverReachTheBackendWithout() {
    IDENTITY.respond(citizen());

    for (var mutation : List.of(PUBLISH, PUBLISH.replace("publishMeeting", "cancelMeeting"))) {
      var response = client.post(ISSUER.accessToken(), mutation, commandInput());
      assertThat(response.errors().toString()).contains("FORBIDDEN");
    }
    assertThat(client.post(ISSUER.accessToken(), CREATE, createInput()).errors().toString())
        .contains("FORBIDDEN");
    assertThat(ENGAGEMENT.calls()).isEmpty();
  }

  @Test
  void anAdministratorPublishesWithItsCommandIdAndVersion() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.respond(
        MeetingCommandResponse.newBuilder()
            .setMeetingId(REF)
            .setStatus("PUBLISHED")
            .setRowVersion(3)
            .build());

    var response = client.post(ISSUER.accessToken(), PUBLISH, commandInput());

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("publishMeeting").toString())
        .contains("status=PUBLISHED", "rowVersion=3");
    var request = (MeetingCommandRequest) ENGAGEMENT.calls().get(0).request();
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getExpectedVersion()).isEqualTo(2);
    assertThat(ENGAGEMENT.calls().get(0).authorization()).isEqualTo("Bearer " + ENGAGEMENT_TOKEN);
  }

  @Test
  void createMapsEveryFieldIncludingTheDate() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.respond(
        MeetingCommandResponse.newBuilder()
            .setMeetingId(REF)
            .setStatus("DRAFT")
            .setRowVersion(1)
            .build());

    var response = client.post(ISSUER.accessToken(), CREATE, createInput());

    assertThat(response.errors()).isEmpty();
    var content = ((CreateMeetingRequest) ENGAGEMENT.calls().get(0).request()).getContent();
    assertThat(content.getTag().getKi()).isEqualTo("Shamuk");
    assertThat(content.getTitle().getEs()).isEqualTo("Rendición de Cuentas 2026");
    assertThat(content.getTitle().getKi()).isEmpty();
    assertThat(content.getLocation().getEs()).isEqualTo("Coliseo de Tupigachi");
    assertThat(content.getScheduledAt().getSeconds()).isEqualTo(1_798_750_800L);
    assertThat(content.getUrgent()).isFalse();
  }

  @Test
  void setActaMapsBlockKindsToTheWireNamesAndTheFileReference() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.respond(
        MeetingCommandResponse.newBuilder()
            .setMeetingId(REF)
            .setStatus("PUBLISHED")
            .setRowVersion(3)
            .build());

    Map<String, Object> input =
        Map.of(
            "input",
            Map.of(
                "commandId",
                Operations.COMMAND,
                "meetingId",
                REF,
                "expectedVersion",
                2,
                "acta",
                Map.of(
                    "blocks",
                    List.of(
                        Map.of("kind", "HEADING", "text", Map.of("es", "Acuerdos", "ki", "Ki")),
                        Map.of("kind", "BULLET", "text", Map.of("es", "Punto"))),
                    "mediaFileId",
                    FILE)));
    var response = client.post(ISSUER.accessToken(), SET_ACTA, input);

    assertThat(response.errors()).isEmpty();
    var acta = ((SetMeetingActaRequest) ENGAGEMENT.calls().get(0).request()).getActa();
    assertThat(acta.getBlocksList())
        .extracting(ActaBlockContent::getKind)
        .containsExactly("heading", "bullet");
    assertThat(acta.getBlocks(0).getText().getKi()).isEqualTo("Ki");
    assertThat(acta.getMediaFileId()).isEqualTo(FILE);
  }

  @Test
  void malformedArgumentsNeverReachTheBackend() {
    IDENTITY.respond(Operations.me(1));
    Map<String, Object> badVersion =
        Map.of(
            "input",
            Map.of("commandId", Operations.COMMAND, "meetingId", REF, "expectedVersion", 0));
    Map<String, Object> badId =
        Map.of("input", Map.of("commandId", "nope", "meetingId", REF, "expectedVersion", 1));

    assertThat(client.post(ISSUER.accessToken(), PUBLISH, badVersion).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(ISSUER.accessToken(), PUBLISH, badId).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(citizenToken(), GET, Map.of("id", "nope")).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(citizenToken(), LIST, Map.of("size", 51)).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(client.post(citizenToken(), CONFIRM, Map.of("id", "nope")).errors().toString())
        .contains("VALIDATION_FAILED");
    assertThat(ENGAGEMENT.calls()).isEmpty();
  }

  @Test
  void anonymousCallersNeverReachTheBackend() {
    assertThat(client.post(null, LIST, Map.of("size", 10)).errors().toString())
        .contains("UNAUTHENTICATED");
    assertThat(client.post(null, CONFIRM, Map.of("id", REF)).errors().toString())
        .contains("UNAUTHENTICATED");
    assertThat(client.post(null, PUBLISH, commandInput()).errors().toString())
        .contains("UNAUTHENTICATED");
    assertThat(ENGAGEMENT.calls()).isEmpty();
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aBackendRejectionIsMappedWithoutLeakingItsDetail() {
    IDENTITY.respond(Operations.me(1));
    ENGAGEMENT.fail(Status.FAILED_PRECONDITION);

    var response = client.post(ISSUER.accessToken(), PUBLISH, commandInput());

    assertThat(response.errors().toString())
        .contains("PRECONDITION_FAILED")
        .doesNotContain("secret-backend-detail");
  }
}
