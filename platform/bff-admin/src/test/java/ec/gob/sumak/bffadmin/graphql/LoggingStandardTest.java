package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import ec.gob.sumak.logging.SumakJsonEncoder;
import io.grpc.Status;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** SCRUM-188: structured log fields, correlation propagation and no sensitive data. */
class LoggingStandardTest extends ComponentTest {
  private static final String CORRELATION = "corr-0123456789";

  @Test
  void logbackUsesTheSharedJsonEncoder() {
    var root =
        ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(Logger.ROOT_LOGGER_NAME);
    var appender = root.getAppender("JSON");

    assertThat(appender).isNotNull();
    var encoder = ((ch.qos.logback.core.ConsoleAppender<?>) appender).getEncoder();
    assertThat(encoder).isInstanceOf(SumakJsonEncoder.class);
  }

  @Test
  void inboundCorrelationIdReachesTheBackendAndTheResponse() {
    IDENTITY.respond(Operations.me(1));

    var result =
        client
            .http()
            .post()
            .uri("/graphql")
            .header("Authorization", "Bearer " + ISSUER.accessToken())
            .header("x-correlation-id", CORRELATION)
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("query", Operations.ME))
            .exchange()
            .expectStatus()
            .isOk()
            .expectHeader()
            .valueEquals("x-correlation-id", CORRELATION);

    assertThat(result).isNotNull();
    assertThat(IDENTITY.calls()).hasSize(1);
    assertThat(IDENTITY.calls().get(0).correlationId()).isEqualTo(CORRELATION);
  }

  @Test
  void aMalformedOrMissingCorrelationIdIsReplaced() {
    IDENTITY.respond(Operations.me(1));
    String token = ISSUER.accessToken();

    for (String inbound : new String[] {"bad id with spaces", null}) {
      var request =
          client
              .http()
              .post()
              .uri("/graphql")
              .header("Authorization", "Bearer " + token)
              .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
      if (inbound != null) {
        request.header("x-correlation-id", inbound);
      }
      request.bodyValue(Map.of("query", Operations.ME)).exchange().expectStatus().isOk();
    }

    assertThat(IDENTITY.calls()).hasSize(2);
    assertThat(IDENTITY.calls())
        .allSatisfy(
            call ->
                assertThat(call.correlationId())
                    .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
  }

  @Test
  void logsCarryStandardFieldsAndNoSensitiveData() {
    String token = ISSUER.accessToken();
    String payload = token.split("\\.")[1];
    IDENTITY.fail(Status.INTERNAL);
    try (var capture = new JsonLogCapture()) {
      client.post(null, Operations.ME, Map.of()).assertRejected("UNAUTHENTICATED");
      client.post(token, Operations.ME, Map.of()).assertRejected("INTERNAL");

      var output = capture.output();
      assertThat(output)
          .contains(
              "\"service\":\"bff-admin\"",
              "\"message\":\"graphql operation started\"",
              "\"level\":\"INFO\"",
              "\"level\":\"WARN\"",
              "\"level\":\"ERROR\"",
              "\"error_code\":\"UNAUTHENTICATED\"",
              "\"error_code\":\"INTERNAL\"",
              "\"correlation_id\":\"",
              "\"operation\":\"MY_ADMIN_IDENTITY\"",
              "\"duration_ms\":")
          .doesNotContain(token, payload, "secret-backend-detail", "Bearer " + token)
          .doesNotContain("timestamp_utc", "severity");
      assertThat(output.lines()).allSatisfy(line -> assertThat(line).startsWith("{"));
    }
  }
}
