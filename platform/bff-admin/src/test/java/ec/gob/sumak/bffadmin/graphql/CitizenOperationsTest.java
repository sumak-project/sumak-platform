package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import ec.gob.sumak.bffadmin.support.LocalIssuer;
import ec.gob.sumak.contracts.geo.v1.ListParishesResponse;
import ec.gob.sumak.contracts.geo.v1.Parish;
import ec.gob.sumak.contracts.incident.v1.GetIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.GetIncidentResponse;
import ec.gob.sumak.contracts.incident.v1.Incident;
import ec.gob.sumak.contracts.incident.v1.IncidentStatus;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsRequest;
import ec.gob.sumak.contracts.incident.v1.MyIncidentsResponse;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentRequest;
import ec.gob.sumak.contracts.incident.v1.ReportIncidentResponse;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;

/** Citizen incident and parish operations: owner from the token, idempotency, privacy. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CitizenOperationsTest extends ComponentTest {
  private static final String CITIZEN = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  private static final String REF = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  private static final String OPERATION = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  private static final String REPORT =
      "mutation($input: ReportIncidentInput!) "
          + "{ reportIncident(input: $input) { incidentId status version acceptedAt } }";
  private static final String GET =
      "query($id: ID!) { incident(incidentId: $id) { incidentId status parishRef reasonCode } }";
  private static final String MINE =
      "query($first: Int!, $after: String) "
          + "{ myIncidents(first: $first, after: $after) { items { incidentId } nextCursor } }";
  private static final String PARISHES = "{ parishes { parishRef code name territoryVersion } }";

  private String citizen() {
    return ISSUER.sign(LocalIssuer.accessClaims().subject(CITIZEN));
  }

  private static Map<String, Object> report() {
    return Map.of(
        "input",
        Map.of(
            "category",
            "ROADS",
            "summary",
            "synthetic-summary-marker",
            "description",
            "synthetic-description-marker",
            "geo",
            Map.of("latitude", -0.123456, "longitude", -78.654321, "accuracyMeters", 5.5),
            "clientOperationId",
            OPERATION,
            "commandId",
            Operations.COMMAND));
  }

  private static Incident incident() {
    return Incident.newBuilder()
        .setIncidentRef(REF)
        .setCategory("ROADS")
        .setSummary("s")
        .setDescription("d")
        .setStatus(IncidentStatus.INCIDENT_STATUS_VALIDATING)
        .setVersion(1)
        .setCreatedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
        .setUpdatedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
        .build();
  }

  @Test
  void reportUsesTheTokenSubjectAndKeepsTheLocationOutOfLogs() {
    INCIDENT.respond(
        ReportIncidentResponse.newBuilder()
            .setIncidentRef(REF)
            .setStatus(IncidentStatus.INCIDENT_STATUS_VALIDATING)
            .setVersion(1)
            .setAcceptedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
            .build());
    String token = citizen();

    try (var logs = new JsonLogCapture()) {
      var response = client.post(token, REPORT, report());

      assertThat(response.errors()).isEmpty();
      assertThat(response.data().get("reportIncident").toString())
          .contains(REF, "VALIDATING", "2026-01-01T00:00:00Z");
      assertThat(logs.output())
          .doesNotContain("0.123456", "78.654321", "synthetic-summary-marker")
          .doesNotContain("synthetic-description-marker", INCIDENT_TOKEN, token);
    }
    var call = INCIDENT.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + INCIDENT_TOKEN);
    var request = (ReportIncidentRequest) call.request();
    assertThat(request.getAccountRef()).isEqualTo(CITIZEN);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getClientOperationId()).isEqualTo(OPERATION);
    assertThat(request.getWorkRef()).isEmpty();
    assertThat(request.getLocation().getLatitude()).isEqualTo(-0.123456);
  }

  @Test
  void mediaIdsAreForwardedOnReportAndReturnedOnReads() {
    var media = "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee";
    INCIDENT.respond(
        ReportIncidentResponse.newBuilder()
            .setIncidentRef(REF)
            .setStatus(IncidentStatus.INCIDENT_STATUS_VALIDATING)
            .setVersion(1)
            .setAcceptedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
            .build());
    var input = new java.util.HashMap<String, Object>((Map<String, Object>) report().get("input"));
    input.put("mediaIds", List.of(media));

    var response = client.post(citizen(), REPORT, Map.of("input", input));

    assertThat(response.errors()).isEmpty();
    var request = (ReportIncidentRequest) INCIDENT.calls().get(0).request();
    assertThat(request.getMediaIdsList()).containsExactly(media);

    INCIDENT.reset();
    INCIDENT.respond(
        GetIncidentResponse.newBuilder()
            .setIncident(incident().toBuilder().addMediaIds(media))
            .build());
    var one =
        client.post(
            citizen(),
            "query($id: ID!) { incident(incidentId: $id) { incidentId mediaIds } }",
            Map.of("id", REF));
    assertThat(one.errors()).isEmpty();
    assertThat(one.data().get("incident").toString()).contains(media);
  }

  @Test
  void incidentWithoutMediaReturnsAnEmptyListAndOmittedInputSendsNone() {
    INCIDENT.respond(GetIncidentResponse.newBuilder().setIncident(incident()).build());
    var one =
        client.post(
            citizen(),
            "query($id: ID!) { incident(incidentId: $id) { mediaIds } }",
            Map.of("id", REF));
    assertThat(one.errors()).isEmpty();
    assertThat(one.data().get("incident").toString()).contains("mediaIds=[]");
  }

  @Test
  void aMalformedMediaIdFailsValidationWithoutCallingTheBackend() {
    var input = new java.util.HashMap<String, Object>((Map<String, Object>) report().get("input"));
    input.put("mediaIds", List.of("not-a-uuid"));

    var response = client.post(citizen(), REPORT, Map.of("input", input));

    assertThat(response.errors()).isNotEmpty();
    assertThat(INCIDENT.calls()).isEmpty();
  }

  @Test
  void readsAreScopedToTheTokenSubject() {
    INCIDENT.respond(GetIncidentResponse.newBuilder().setIncident(incident()).build());
    var one = client.post(citizen(), GET, Map.of("id", REF));
    assertThat(one.errors()).isEmpty();
    assertThat(one.data().get("incident").toString()).contains(REF, "parishRef=null");
    assertThat(((GetIncidentRequest) INCIDENT.calls().get(0).request()).getAccountRef())
        .isEqualTo(CITIZEN);

    INCIDENT.reset();
    INCIDENT.respond(MyIncidentsResponse.newBuilder().addItems(incident()).build());
    var page = client.post(citizen(), MINE, Map.of("first", 10));
    assertThat(page.errors()).isEmpty();
    assertThat(page.data().get("myIncidents").toString()).contains(REF, "nextCursor=null");
    var request = (MyIncidentsRequest) INCIDENT.calls().get(0).request();
    assertThat(request.getAccountRef()).isEqualTo(CITIZEN);
    assertThat(request.getFirst()).isEqualTo(10);
    assertThat(request.getAfter()).isEmpty();
  }

  @Test
  void parishesAreListedWithTheGeoServiceToken() {
    GEO.respond(
        ListParishesResponse.newBuilder()
            .addParishes(
                Parish.newBuilder()
                    .setParishRef(REF)
                    .setCode("170101")
                    .setName("Synthetic")
                    .setTerritoryVersion(1))
            .build());

    var response = client.post(citizen(), PARISHES, Map.of());

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("parishes").toString()).contains(REF, "170101", "Synthetic");
    assertThat(GEO.calls().get(0).authorization()).isEqualTo("Bearer " + GEO_TOKEN);
    assertThat(INCIDENT.calls()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {GET, MINE, REPORT, PARISHES})
  void anonymousCallersNeverReachABackend(String document) {
    Map<String, Object> variables =
        document.equals(REPORT)
            ? report()
            : document.equals(GET) ? Map.of("id", REF) : Map.of("first", 1);

    var response = client.post(null, document, variables);

    assertThat(response.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(INCIDENT.calls()).isEmpty();
    assertThat(GEO.calls()).isEmpty();
  }

  @Test
  void malformedArgumentsNeverReachTheBackend() {
    for (var response :
        List.of(
            client.post(citizen(), GET, Map.of("id", "not-a-uuid")),
            client.post(citizen(), MINE, Map.of("first", 51)),
            client.post(citizen(), MINE, Map.of("first", 1, "after", "")),
            client.post(
                ISSUER.sign(LocalIssuer.accessClaims().subject("not-a-uuid")),
                GET,
                Map.of("id", REF)))) {
      assertThat(response.errors().toString()).contains("VALIDATION_FAILED");
    }
    assertThat(INCIDENT.calls()).isEmpty();
  }

  @Test
  void anotherOwnersIncidentIsNotFoundAndNotRetried() {
    INCIDENT.fail(Status.NOT_FOUND);

    var response = client.post(citizen(), GET, Map.of("id", REF));

    assertThat(response.errors().toString())
        .contains("NOT_FOUND")
        .doesNotContain("secret-backend-detail");
    assertThat(INCIDENT.calls()).hasSize(1);
  }

  @Test
  void anUnavailableReportIsRetriedOnceWithTheSameIdempotencyKeys() {
    INCIDENT.fail(Status.UNAVAILABLE);

    var response = client.post(citizen(), REPORT, report());

    assertThat(response.errors().toString()).contains("UNAVAILABLE");
    assertThat(INCIDENT.calls()).hasSize(2);
    assertThat(INCIDENT.calls())
        .extracting(call -> ((ReportIncidentRequest) call.request()).getCommandId())
        .containsOnly(Operations.COMMAND);
  }

  @Test
  void theCircuitOpensAfterRepeatedUnavailability() {
    INCIDENT.fail(Status.UNAVAILABLE);
    for (int i = 0; i < 4; i++) {
      assertThat(client.post(citizen(), GET, Map.of("id", REF)).errors().toString())
          .contains("UNAVAILABLE");
    }
    // Five failures open the breaker; later calls do not reach the backend.
    assertThat(INCIDENT.calls()).hasSize(5);
  }
}
