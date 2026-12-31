package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import ec.gob.sumak.contracts.works.v1.PublishWorkRequest;
import ec.gob.sumak.contracts.works.v1.PublishWorkResponse;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherRequest;
import ec.gob.sumak.contracts.works.v1.RegisterPaymentVoucherResponse;
import ec.gob.sumak.contracts.works.v1.WorkCard;
import ec.gob.sumak.contracts.works.v1.WorksRequest;
import ec.gob.sumak.contracts.works.v1.WorksResponse;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;

/** Works operations: caller token forwarded, idempotency keys, resilience, error mapping. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class WorksOperationsTest extends ComponentTest {
  private static final String REF = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  private static final String PUBLISH =
      "mutation($input: PublishWorkInput!) "
          + "{ publishWork(input: $input) { workId publicationVersion version } }";
  private static final String VOUCHER =
      "mutation($input: RegisterPaymentVoucherInput!) "
          + "{ registerPaymentVoucher(input: $input) { certificateRef requestRef state version } }";
  private static final String WORKS =
      "query($parishRef: ID, $first: Int!, $after: String) "
          + "{ works(parishRef: $parishRef, first: $first, after: $after) "
          + "{ items { workId title parishRef publicationVersion publishedAt incidentRef } "
          + "nextCursor } }";

  private static Map<String, Object> voucherInput(String amount) {
    return Map.of(
        "input",
        Map.of(
            "certificateRef", REF,
            "workId", REF,
            "lineRef", REF,
            "requestRef", Operations.COMMAND,
            "claimedAmount", amount));
  }

  @Test
  void publishWorkForwardsTheCallerTokenAndTheCommandId() {
    WORKS_SERVER.respond(
        PublishWorkResponse.newBuilder()
            .setWorkRef(REF)
            .setPublicationVersion(1)
            .setVersion(4)
            .build());
    String token = ISSUER.accessToken();

    try (var logs = new JsonLogCapture()) {
      var response =
          client.post(
              token,
              PUBLISH,
              Map.of(
                  "input",
                  Map.of("workId", REF, "expectedVersion", 3, "commandId", Operations.COMMAND)));

      assertThat(response.errors()).isEmpty();
      assertThat(response.data().get("publishWork").toString())
          .contains(REF, "publicationVersion=1", "version=4");
      assertThat(logs.output()).doesNotContain(token);
    }
    var call = WORKS_SERVER.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + token);
    var request = (PublishWorkRequest) call.request();
    assertThat(request.getWorkRef()).isEqualTo(REF);
    assertThat(request.getExpectedVersion()).isEqualTo(3);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getIncidentRef()).isEmpty();
    assertThat(request.getContext().getRequestId()).isNotEmpty();
  }

  @Test
  void registerPaymentVoucherMapsEveryFieldAndKeepsTheExactAmount() {
    WORKS_SERVER.respond(
        RegisterPaymentVoucherResponse.newBuilder()
            .setCertificateRef(REF)
            .setRequestRef(Operations.COMMAND)
            .setState("PENDING_FUNDS")
            .setVersion(1)
            .build());

    var response = client.post(ISSUER.accessToken(), VOUCHER, voucherInput("125.50"));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("registerPaymentVoucher").toString())
        .contains(REF, "state=PENDING_FUNDS", "version=1");
    var request = (RegisterPaymentVoucherRequest) WORKS_SERVER.calls().get(0).request();
    assertThat(request.getCertificateRef()).isEqualTo(REF);
    assertThat(request.getWorkRef()).isEqualTo(REF);
    assertThat(request.getLineRef()).isEqualTo(REF);
    assertThat(request.getRequestRef()).isEqualTo(Operations.COMMAND);
    assertThat(request.getClaimedAmount()).isEqualTo("125.50");
  }

  @Test
  void publishedWorksAreListedWithTheirCursor() {
    WORKS_SERVER.respond(
        WorksResponse.newBuilder()
            .addItems(
                WorkCard.newBuilder()
                    .setWorkRef(REF)
                    .setTitle("Synthetic bridge")
                    .setParishRef(REF)
                    .setPublicationVersion(2)
                    .setPublishedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L)))
            .setNextCursor("next")
            .build());

    var response = client.post(ISSUER.accessToken(), WORKS, Map.of("first", 10));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("works").toString())
        .contains(REF, "Synthetic bridge", "2026-01-01T00:00:00Z", "nextCursor=next");
    assertThat(response.data().get("works").toString()).contains("incidentRef=null");
    var request = (WorksRequest) WORKS_SERVER.calls().get(0).request();
    assertThat(request.getFirst()).isEqualTo(10);
    assertThat(request.getParishRef()).isEmpty();
    assertThat(request.getAfter()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {PUBLISH, WORKS})
  void anonymousCallersNeverReachTheBackend(String document) {
    Map<String, Object> variables =
        document.equals(PUBLISH)
            ? Map.of(
                "input",
                Map.of("workId", REF, "expectedVersion", 1, "commandId", Operations.COMMAND))
            : Map.of("first", 1);

    var response = client.post(null, document, variables);

    assertThat(response.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(WORKS_SERVER.calls()).isEmpty();
  }

  @Test
  void malformedArgumentsNeverReachTheBackend() {
    for (var response :
        List.of(
            client.post(
                ISSUER.accessToken(),
                PUBLISH,
                Map.of("input", Map.of("workId", "nope", "expectedVersion", 1, "commandId", REF))),
            client.post(ISSUER.accessToken(), WORKS, Map.of("first", 51)),
            client.post(ISSUER.accessToken(), WORKS, Map.of("first", 1, "after", "")),
            client.post(ISSUER.accessToken(), WORKS, Map.of("first", 1, "parishRef", "nope")),
            client.post(ISSUER.accessToken(), VOUCHER, voucherInput("")))) {
      assertThat(response.errors().toString()).contains("VALIDATION_FAILED");
    }
    assertThat(WORKS_SERVER.calls()).isEmpty();
  }

  @Test
  void aBackendRejectionIsMappedWithoutLeakingItsDetail() {
    WORKS_SERVER.fail(Status.PERMISSION_DENIED);

    var response = client.post(ISSUER.accessToken(), VOUCHER, voucherInput("10.00"));

    assertThat(response.errors().toString())
        .contains("FORBIDDEN")
        .doesNotContain("secret-backend-detail");
    assertThat(WORKS_SERVER.calls()).hasSize(1);
  }

  @Test
  void anUnavailableCommandIsRetriedOnceWithTheSameRequestRef() {
    WORKS_SERVER.fail(Status.UNAVAILABLE);

    var response = client.post(ISSUER.accessToken(), VOUCHER, voucherInput("10.00"));

    assertThat(response.errors().toString()).contains("UNAVAILABLE");
    assertThat(WORKS_SERVER.calls()).hasSize(2);
    assertThat(WORKS_SERVER.calls())
        .extracting(call -> ((RegisterPaymentVoucherRequest) call.request()).getRequestRef())
        .containsOnly(Operations.COMMAND);
  }

  @Test
  void theCircuitOpensAfterRepeatedUnavailability() {
    WORKS_SERVER.fail(Status.UNAVAILABLE);
    for (int i = 0; i < 4; i++) {
      assertThat(client.post(ISSUER.accessToken(), WORKS, Map.of("first", 1)).errors().toString())
          .contains("UNAVAILABLE");
    }
    // Five failures open the breaker; later calls do not reach the backend.
    assertThat(WORKS_SERVER.calls()).hasSize(5);
  }

  private static final String CARD_FIELDS =
      "workId title status cup description titleKi sectorName categoryName workType fiscalYear"
          + " plannedStart plannedEnd termMonths plannedAmount remainingAmount physicalProgress"
          + " financialProgress supervisorName phase carryover version";

  private static Map<String, Object> workInput() {
    return Map.ofEntries(
        Map.entry("title", "Asfaltado Calle Sucre"),
        Map.entry("description", "Descripcion"),
        Map.entry("cup", "SYN-TRK-0001"),
        Map.entry("parishRef", REF),
        Map.entry("programRef", REF),
        Map.entry("budgetLineRef", REF),
        Map.entry("sectorName", "Tabacundo Centro"),
        Map.entry("categoryName", "Vialidad y Transporte"),
        Map.entry("workType", "ROADS"),
        Map.entry("fiscalYear", 2026),
        Map.entry("plannedStart", "2026-05-25"),
        Map.entry("plannedEnd", "2026-08-25"),
        Map.entry("plannedAmount", "22000.00"),
        Map.entry("supervisorName", "Ing. Juan Perez"));
  }

  @Test
  void publicWorksMapsTheTrackingCardForCitizens() {
    WORKS_SERVER.respond(
        WorksResponse.newBuilder()
            .addItems(
                WorkCard.newBuilder()
                    .setWorkRef(REF)
                    .setTitle("Asfaltado Calle Sucre")
                    .setParishRef(REF)
                    .setProgramRef(REF)
                    .setBudgetLineRef(REF)
                    .setPublishedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
                    .setStatus("IN_PROGRESS")
                    .setCup("SYN-TRK-0001")
                    .setPlannedAmount("22000.00")
                    .setRemainingAmount("8800.00")
                    .setPhysicalProgress(45)
                    .setFinancialProgress(60)
                    .setTermMonths(3)
                    .setPhase(1)
                    .setVersion(2))
            .build());

    var response =
        client.post(
            ISSUER.accessToken(),
            "query($first: Int!) { publicWorks(first: $first) { items { " + CARD_FIELDS + " } } }",
            Map.of("first", 50));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("publicWorks").toString())
        .contains(
            "remainingAmount=8800.00", "physicalProgress=45.0", "termMonths=3", "titleKi=null");
    assertThat(WORKS_SERVER.calls().get(0).request()).isInstanceOf(WorksRequest.class);
  }

  @Test
  void createWorkForwardsEveryFieldAndTheCommandId() {
    WORKS_SERVER.respond(
        ec.gob.sumak.contracts.works.v1.WorkChangeResponse.newBuilder()
            .setWorkRef(REF)
            .setVersion(1)
            .build());

    var response =
        client.post(
            ISSUER.accessToken(),
            "mutation($input: CreateWorkInput!) { createWork(input: $input) { workId version } }",
            Map.of("input", Map.of("commandId", Operations.COMMAND, "work", workInput())));

    assertThat(response.errors()).isEmpty();
    var request =
        (ec.gob.sumak.contracts.works.v1.CreateWorkRequest) WORKS_SERVER.calls().get(0).request();
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getWork().getCup()).isEqualTo("SYN-TRK-0001");
    assertThat(request.getWork().getPlannedAmount()).isEqualTo("22000.00");
    assertThat(request.getWork().getSectorRef()).isEmpty();
  }

  @Test
  void updateAndProgressForwardTheVersionAndValues() {
    WORKS_SERVER.respond(
        ec.gob.sumak.contracts.works.v1.WorkChangeResponse.newBuilder()
            .setWorkRef(REF)
            .setVersion(5)
            .build());

    var response =
        client.post(
            ISSUER.accessToken(),
            "mutation($input: UpdateWorkProgressInput!) "
                + "{ updateWorkProgress(input: $input) { workId version } }",
            Map.of(
                "input",
                Map.of(
                    "workId",
                    REF,
                    "expectedVersion",
                    4,
                    "commandId",
                    Operations.COMMAND,
                    "physicalProgress",
                    45.5,
                    "financialProgress",
                    60,
                    "phase",
                    1)));

    assertThat(response.errors()).isEmpty();
    var request =
        (ec.gob.sumak.contracts.works.v1.UpdateWorkProgressRequest)
            WORKS_SERVER.calls().get(0).request();
    assertThat(request.getExpectedVersion()).isEqualTo(4);
    assertThat(request.getPhysicalProgress()).isEqualTo(45.5);
    assertThat(request.getPhase()).isEqualTo(1);
  }

  @Test
  void createWorkRejectsMalformedInputBeforeTheBackendAndAnonymousCallers() {
    var bad = new java.util.HashMap<>(workInput());
    bad.put("parishRef", "nope");
    var mutation = "mutation($input: CreateWorkInput!) { createWork(input: $input) { workId } }";

    var malformed =
        client.post(
            ISSUER.accessToken(),
            mutation,
            Map.of("input", Map.of("commandId", Operations.COMMAND, "work", bad)));
    var anonymous =
        client.post(
            null,
            mutation,
            Map.of("input", Map.of("commandId", Operations.COMMAND, "work", workInput())));

    assertThat(malformed.errors().toString()).contains("VALIDATION_FAILED");
    assertThat(anonymous.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(WORKS_SERVER.calls()).isEmpty();
  }

  @Test
  void aDuplicateCupIsAConflict() {
    WORKS_SERVER.fail(Status.ALREADY_EXISTS);

    var response =
        client.post(
            ISSUER.accessToken(),
            "mutation($input: CreateWorkInput!) { createWork(input: $input) { workId } }",
            Map.of("input", Map.of("commandId", Operations.COMMAND, "work", workInput())));

    assertThat(response.errors().toString()).contains("CONFLICT");
  }
}
