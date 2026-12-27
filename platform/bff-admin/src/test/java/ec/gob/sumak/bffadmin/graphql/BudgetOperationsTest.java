package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import ec.gob.sumak.contracts.budget.v1.AddBudgetLineRequest;
import ec.gob.sumak.contracts.budget.v1.AddFundingSourceRequest;
import ec.gob.sumak.contracts.budget.v1.CommandResponse;
import ec.gob.sumak.contracts.budget.v1.CreateFiscalYearRequest;
import ec.gob.sumak.contracts.budget.v1.FundingKind;
import ec.gob.sumak.contracts.budget.v1.PublishBudgetVersionRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudget;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsResponse;
import io.grpc.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;

/** Budget operations: caller token forwarded, idempotency keys, resilience, error mapping. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class BudgetOperationsTest extends ComponentTest {
  private static final String REF = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  private static final String YEAR =
      "mutation($input: CreateFiscalYearInput!) "
          + "{ createFiscalYear(input: $input) { resourceRef version sequence } }";
  private static final String SOURCE =
      "mutation($input: AddFundingSourceInput!) "
          + "{ addFundingSource(input: $input) { resourceRef version } }";
  private static final String LINE =
      "mutation($input: AddBudgetLineInput!) "
          + "{ addBudgetLine(input: $input) { resourceRef version } }";
  private static final String PUBLISH =
      "mutation($input: PublishBudgetVersionInput!) "
          + "{ publishBudgetVersion(input: $input) { resourceRef version sequence } }";
  private static final String PUBLISHED =
      "query($year: Int, $first: Int!, $after: String) "
          + "{ publishedBudgets(year: $year, first: $first, after: $after) "
          + "{ items { budgetVersionRef year publicationVersion publishedAt totalCodified "
          + "totalCommitted totalAccrued lineCount } nextCursor } }";

  private static CommandResponse created() {
    return CommandResponse.newBuilder().setResourceRef(REF).setVersion(1).setSequence(2).build();
  }

  @Test
  void createFiscalYearForwardsTheCallerTokenAndTheCommandId() {
    BUDGET.respond(created());
    String token = ISSUER.accessToken();

    try (var logs = new JsonLogCapture()) {
      var response =
          client.post(
              token, YEAR, Map.of("input", Map.of("year", 2027, "commandId", Operations.COMMAND)));

      assertThat(response.errors()).isEmpty();
      assertThat(response.data().get("createFiscalYear").toString()).contains(REF, "version=1");
      assertThat(logs.output()).doesNotContain(token);
    }
    var call = BUDGET.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + token);
    var request = (CreateFiscalYearRequest) call.request();
    assertThat(request.getYear()).isEqualTo(2027);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(request.getContext().getRequestId()).isNotEmpty();
  }

  @Test
  void commandsMapEveryFieldIncludingTheEnumAndAmounts() {
    BUDGET.respond(created());
    var source =
        client.post(
            ISSUER.accessToken(),
            SOURCE,
            Map.of(
                "input",
                Map.of(
                    "fiscalYearRef", REF,
                    "code", "FS-1",
                    "name", "Synthetic source",
                    "kind", "TRANSFER",
                    "estimatedAmount", "1000.50",
                    "commandId", Operations.COMMAND)));
    assertThat(source.errors()).isEmpty();
    var sourceRequest = (AddFundingSourceRequest) BUDGET.calls().get(0).request();
    assertThat(sourceRequest.getKind()).isEqualTo(FundingKind.FUNDING_KIND_TRANSFER);
    assertThat(sourceRequest.getEstimatedAmount()).isEqualTo("1000.50");

    BUDGET.reset();
    BUDGET.respond(created());
    var line =
        client.post(
            ISSUER.accessToken(),
            LINE,
            Map.of(
                "input",
                Map.ofEntries(
                    Map.entry("budgetVersionRef", REF),
                    Map.entry("programRef", REF),
                    Map.entry("classifierItemRef", REF),
                    Map.entry("fundingSourceRef", REF),
                    Map.entry("initialAmount", "10.00"),
                    Map.entry("codifiedAmount", "10.00"),
                    Map.entry("committedAmount", "5.00"),
                    Map.entry("accruedAmount", "4.00"),
                    Map.entry("paidAmount", "3.00"),
                    Map.entry("commandId", Operations.COMMAND))));
    assertThat(line.errors()).isEmpty();
    var lineRequest = (AddBudgetLineRequest) BUDGET.calls().get(0).request();
    assertThat(lineRequest.getPaidAmount()).isEqualTo("3.00");
    assertThat(lineRequest.getBudgetVersionRef()).isEqualTo(REF);
  }

  @Test
  void publishCarriesTheExpectedVersion() {
    BUDGET.respond(created());

    var response =
        client.post(
            ISSUER.accessToken(),
            PUBLISH,
            Map.of(
                "input",
                Map.of(
                    "budgetVersionRef",
                    REF,
                    "expectedVersion",
                    3,
                    "commandId",
                    Operations.COMMAND)));

    assertThat(response.errors()).isEmpty();
    var request = (PublishBudgetVersionRequest) BUDGET.calls().get(0).request();
    assertThat(request.getExpectedVersion()).isEqualTo(3);
  }

  @Test
  void publishedBudgetsAreListedWithTheirTotals() {
    BUDGET.respond(
        PublishedBudgetsResponse.newBuilder()
            .addItems(
                PublishedBudget.newBuilder()
                    .setBudgetVersionRef(REF)
                    .setYear(2027)
                    .setPublicationVersion(1)
                    .setPublishedAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
                    .setTotalCodified("100.00")
                    .setTotalCommitted("50.00")
                    .setTotalAccrued("40.00")
                    .setLineCount(7))
            .setNextCursor("next")
            .build());

    var response = client.post(ISSUER.accessToken(), PUBLISHED, Map.of("year", 2027, "first", 10));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("publishedBudgets").toString())
        .contains(REF, "100.00", "2026-01-01T00:00:00Z", "lineCount=7", "nextCursor=next");
    var request = (PublishedBudgetsRequest) BUDGET.calls().get(0).request();
    assertThat(request.getYear()).isEqualTo(2027);
    assertThat(request.getFirst()).isEqualTo(10);
    assertThat(request.getAfter()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {YEAR, PUBLISHED})
  void anonymousCallersNeverReachTheBackend(String document) {
    Map<String, Object> variables =
        document.equals(YEAR)
            ? Map.of("input", Map.of("year", 2027, "commandId", Operations.COMMAND))
            : Map.of("first", 1);

    var response = client.post(null, document, variables);

    assertThat(response.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(BUDGET.calls()).isEmpty();
  }

  @Test
  void malformedArgumentsNeverReachTheBackend() {
    for (var response :
        List.of(
            client.post(
                ISSUER.accessToken(),
                YEAR,
                Map.of("input", Map.of("year", 2027, "commandId", "not-a-uuid"))),
            client.post(ISSUER.accessToken(), PUBLISHED, Map.of("first", 51)),
            client.post(ISSUER.accessToken(), PUBLISHED, Map.of("first", 1, "after", "")),
            client.post(
                ISSUER.accessToken(),
                PUBLISH,
                Map.of(
                    "input",
                    Map.of(
                        "budgetVersionRef",
                        "nope",
                        "expectedVersion",
                        1,
                        "commandId",
                        Operations.COMMAND))))) {
      assertThat(response.errors().toString()).contains("VALIDATION_FAILED");
    }
    assertThat(BUDGET.calls()).isEmpty();
  }

  @Test
  void aBackendRejectionIsMappedWithoutLeakingItsDetail() {
    BUDGET.fail(Status.PERMISSION_DENIED);

    var response =
        client.post(
            ISSUER.accessToken(),
            YEAR,
            Map.of("input", Map.of("year", 2027, "commandId", Operations.COMMAND)));

    assertThat(response.errors().toString())
        .contains("FORBIDDEN")
        .doesNotContain("secret-backend-detail");
    assertThat(BUDGET.calls()).hasSize(1);
  }

  @Test
  void anUnavailableCommandIsRetriedOnceWithTheSameCommandId() {
    BUDGET.fail(Status.UNAVAILABLE);

    var response =
        client.post(
            ISSUER.accessToken(),
            YEAR,
            Map.of("input", Map.of("year", 2027, "commandId", Operations.COMMAND)));

    assertThat(response.errors().toString()).contains("UNAVAILABLE");
    assertThat(BUDGET.calls()).hasSize(2);
    assertThat(BUDGET.calls())
        .extracting(call -> ((CreateFiscalYearRequest) call.request()).getCommandId())
        .containsOnly(Operations.COMMAND);
  }

  @Test
  void theCircuitOpensAfterRepeatedUnavailability() {
    BUDGET.fail(Status.UNAVAILABLE);
    for (int i = 0; i < 4; i++) {
      assertThat(
              client.post(ISSUER.accessToken(), PUBLISHED, Map.of("first", 1)).errors().toString())
          .contains("UNAVAILABLE");
    }
    // Five failures open the breaker; later calls do not reach the backend.
    assertThat(BUDGET.calls()).hasSize(5);
  }
}
