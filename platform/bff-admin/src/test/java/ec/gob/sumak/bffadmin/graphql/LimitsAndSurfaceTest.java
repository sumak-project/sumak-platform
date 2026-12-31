package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.schema.GraphQLAppliedDirective;
import graphql.schema.GraphQLFieldDefinition;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Flux;

/** SCRUM-69: exposed surface and request limits with their defaults. */
class LimitsAndSurfaceTest extends ComponentTest {
  @Autowired GraphQlSource graphQl;

  @Test
  void theSchemaIsExactlyThePackagedContracts() throws Exception {
    var schema = graphQl.schema();

    assertThat(schema.getQueryType().getFieldDefinitions())
        .extracting(GraphQLFieldDefinition::getName)
        .containsExactlyInAnyOrder(
            "myAdminIdentity",
            "institutionalUsers",
            "configuration",
            "ageThresholds",
            "featureAvailability",
            "myTelegramLink",
            "incident",
            "myIncidents",
            "parishes",
            "publishedBudgets",
            "works",
            "publicWorks",
            "votingProcesses",
            "votingProcess",
            "news",
            "newsArticle",
            "managedNews",
            "managedNewsArticle",
            "meetings",
            "meeting",
            "managedMeetings",
            "managedMeeting");
    assertThat(schema.getMutationType().getFieldDefinitions())
        .extracting(GraphQLFieldDefinition::getName)
        .containsExactlyInAnyOrder(
            "linkInstitutionalUser",
            "assignInstitutionalRoles",
            "setInstitutionalUserStatus",
            "updateAgeThresholds",
            "createTelegramLink",
            "registerMyDevice",
            "revokeMyDevice",
            "reportIncident",
            "createFiscalYear",
            "createBudgetVersion",
            "addFundingSource",
            "addBudgetProgram",
            "addBudgetLine",
            "publishBudgetVersion",
            "closeFiscalYear",
            "publishWork",
            "createWork",
            "updateWork",
            "updateWorkProgress",
            "registerPaymentVoucher",
            "createUploadIntent",
            "confirmMediaUpload",
            "refreshUploadIntent",
            "createVotingProcess",
            "updateVotingProcess",
            "addVotingOption",
            "updateVotingOption",
            "openVotingProcess",
            "closeVotingProcess",
            "createNews",
            "updateNews",
            "publishNews",
            "archiveNews",
            "createMeeting",
            "updateMeeting",
            "publishMeeting",
            "cancelMeeting",
            "setMeetingActa",
            "publishMeetingActa",
            "confirmMeetingAttendance");
    assertThat(schema.getSubscriptionType()).isNull();
    for (String contract :
        new String[] {
          "identity-v1.graphqls",
          "citizen-registration-v1.graphqls",
          "config-v1.graphqls",
          "notification-v1.graphqls",
          "incident-v1.graphqls",
          "geo-v1.graphqls",
          "budget-v1.graphqls",
          "works-v1.graphqls",
          "media-v1.graphqls",
          "voting-v1.graphqls",
          "engagement-v1.graphqls"
        }) {
      try (var packaged = getClass().getResourceAsStream("/contracts/graphql/" + contract)) {
        assertThat(new String(packaged.readAllBytes(), StandardCharsets.UTF_8))
            .isEqualTo(Files.readString(Path.of("../../contracts/graphql/" + contract)));
      }
    }
    // The merge keeps the arguments and directives of both contracts.
    for (var root : List.of(schema.getQueryType(), schema.getMutationType())) {
      for (var field : root.getFieldDefinitions()) {
        // Self-service Telegram operations are not scoped to institutional administration.
        if (field.getName().endsWith("TelegramLink")
            || field.getName().endsWith("MyDevice")
            || Set.of(
                    "incident",
                    "myIncidents",
                    "reportIncident",
                    "parishes",
                    "publicWorks",
                    "votingProcesses",
                    "votingProcess",
                    "news",
                    "newsArticle",
                    "meetings",
                    "meeting",
                    "confirmMeetingAttendance",
                    "createUploadIntent",
                    "confirmMediaUpload",
                    "refreshUploadIntent")
                .contains(field.getName())) {
          assertThat(field.getAppliedDirectives())
              .extracting(GraphQLAppliedDirective::getName)
              .containsExactly("requiresAction");
          continue;
        }
        assertThat(field.getAppliedDirectives())
            .extracting(GraphQLAppliedDirective::getName)
            .contains("requiresInstitutionalScope");
      }
    }
  }

  @Test
  void introspectionIsDisabled() {
    var response = client.post(ISSUER.accessToken(), "{ __schema { types { name } } }", Map.of());

    assertThat(response.errors()).isNotEmpty();
    assertThat(response.body().toString()).doesNotContain("AdminIdentity");
  }

  @Test
  void graphiqlSchemaAndRestRoutesAreNotServed() {
    for (String path : new String[] {"/graphiql", "/graphql/schema", "/users", "/env", "/info"}) {
      client.http().get().uri(path).exchange().expectStatus().isNotFound();
    }
  }

  @Test
  void onlyHealthEndpointsAreExposed() {
    for (String path :
        new String[] {"/health", "/health/live", "/health/ready", "/health/startup"}) {
      client.http().get().uri(path).exchange().expectStatus().isOk();
    }
  }

  @Test
  void corsIsOffByDefault() {
    client
        .http()
        .options()
        .uri("/graphql")
        .header("Origin", "https://synthetic.example")
        .header("Access-Control-Request-Method", "POST")
        .exchange()
        .expectHeader()
        .doesNotExist("Access-Control-Allow-Origin")
        .expectHeader()
        .doesNotExist("Access-Control-Allow-Headers");
  }

  @Test
  void oneFullPageFitsTheComplexityLimitAndTwoDoNot() {
    IDENTITY.respond(Operations.page());
    String token = ISSUER.accessToken();

    var full = client.post(token, Operations.USERS, Map.of("first", 100));
    assertThat(full.errors()).isEmpty();
    IDENTITY.reset();

    String page = "institutionalUsers(first: 100) { edges { node { %s } } }";
    String fields = "accountRef issuer staffSubject status version " + Operations.ROLES;
    client
        .post(
            token,
            "{ a: " + page.formatted(fields) + " b: " + page.formatted(fields) + " }",
            Map.of())
        .assertRejected("VALIDATION_FAILED");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void aliasedOperationsAreBoundedByCost() {
    String aliases =
        IntStream.range(0, 20)
            .mapToObj(index -> "a" + index + ": myAdminIdentity { version }")
            .collect(Collectors.joining(" ", "{ ", " }"));

    client.post(ISSUER.accessToken(), aliases, Map.of()).assertRejected("VALIDATION_FAILED");

    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void oversizedDeclaredBodiesAreRejected() {
    client
        .http()
        .post()
        .uri("/graphql")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue("{\"query\":\"" + " ".repeat(70_000) + "{ __typename }\"}")
        .exchange()
        .expectStatus()
        .isEqualTo(413);
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void oversizedStreamedBodiesAreRejected() {
    var factory = DefaultDataBufferFactory.sharedInstance;
    Flux<DataBuffer> chunks =
        Flux.range(0, 100)
            .map(index -> factory.wrap(" ".repeat(1_024).getBytes(StandardCharsets.UTF_8)));

    client
        .http()
        .post()
        .uri("/graphql")
        .contentType(MediaType.APPLICATION_JSON)
        .body(BodyInserters.fromDataBuffers(chunks))
        .exchange()
        .expectStatus()
        .isEqualTo(413);
    assertThat(IDENTITY.calls()).isEmpty();
  }
}
