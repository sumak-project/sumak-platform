package ec.gob.sumak.identity.infrastructure.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** SCRUM-70 security gate: secrets and PII never reach a formatted log line. Synthetic data. */
class SanitizedJsonLogFormatterTest {

  private static final String LOGGER = "identity.test.redaction";
  // Assembled so the repository secret scan does not read this synthetic value as a real token.
  private static final String JWT =
      String.join(
          ".", "eyJhbGciOiJSUzI1NiJ9", "eyJzdWIiOiJzeW50aGV0aWMifQ", "c3ludGhldGljLXNpZ25hdHVyZQ");
  private static final String SUBJECT = "synthetic-subject-42";
  private static final String[] SENSITIVE = {
    JWT,
    "opaque-bearer-abc123",
    "Sup3r-Secret!",
    "1710034065",
    "deadbeefsignature",
    "AKIASYNTHETIC",
    "ana.synthetic@example.org",
    SUBJECT
  };
  private static final String ALL =
      "jwt "
          + JWT
          + " Authorization: Bearer opaque-bearer-abc123 password=Sup3r-Secret! cedula 1710034065"
          + " url https://bucket.example.org/k?X-Amz-Credential=AKIASYNTHETIC&X-Amz-Signature="
          + "deadbeefsignature mail ana.synthetic@example.org subject="
          + SUBJECT;

  @AfterEach
  void clearContext() {
    MDC.clear();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "token eyJhbGciOiJIUzI1NiJ9.eyJhIjoxfQ.c2ln rejected | eyJhIjoxfQ",
        "header Bearer opaque-value-1 | opaque-value-1",
        "header Basic dXNlcjpwYXNz | dXNlcjpwYXNz",
        "password=hunter2-synthetic | hunter2-synthetic",
        "IDENTITY_DB_PASSWORD=hunter2-synthetic | hunter2-synthetic",
        "client_secret=hunter2-synthetic | hunter2-synthetic",
        "clientSecret: hunter2-synthetic | hunter2-synthetic",
        "{\"access_token\":\"opaque-value-2\"} | opaque-value-2",
        "cedula=1710034065 | 1710034065",
        "taxpayer 1710034065001 | 1710034065001",
        "get https://h.example.org/o?sig=abc123signed | abc123signed",
        "relative /o?X-Amz-Signature=abc123signed | abc123signed",
        "db jdbc:postgresql://app:hunter2@db:5432/identity | hunter2",
        "contact ana.synthetic@example.org | ana.synthetic",
        "oidc_subject=synthetic-subject-7 | synthetic-subject-7",
        "sub: synthetic-subject-7 | synthetic-subject-7",
        "ERROR Key (issuer, subject)=(https://i.example.org, abc-77) already exists. | abc-77",
        "ERROR Failing row contains (1, abc-77, STAFF). | abc-77"
      })
  void redactsRecognisableValuesInTheMessage(String message, String secret) {
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER).error(message);

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .contains(LogRedactor.MASK)
          .doesNotContain(secret);
    }
  }

  @Test
  void redactsFormattedArgumentsAndDropsUnusedOnes() {
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER).info("library said {}", ALL, SUBJECT);

      assertThat(capture.lines()).singleElement().asString().doesNotContain(SENSITIVE);
    }
  }

  @Test
  void dropsUnknownMdcEntriesAndKeyValuesAndRejectsMalformedAllowedOnes() {
    MDC.put("authorization", ALL);
    MDC.put("subject", SUBJECT);
    MDC.put("traceId", JWT);
    MDC.put("spanId", SUBJECT);
    MDC.put("request_id", "ana.synthetic@example.org");
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER)
          .atWarn()
          .addKeyValue("subject", SUBJECT)
          .addKeyValue("token", JWT)
          .addKeyValue("operation", SUBJECT)
          .addKeyValue("outcome", "ana.synthetic@example.org")
          .addKeyValue("error_code", ALL)
          .addKeyValue("reason", "Sup3r-Secret!")
          .addKeyValue("duration_ms", "deadbeefsignature")
          .log("synthetic event");

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .contains("\"message\":\"synthetic event\"")
          .doesNotContain(SENSITIVE)
          .doesNotContain(
              "trace_id", "span_id", "request_id", "\"operation\"", "\"outcome\"", "error_code");
    }
  }

  @Test
  void keepsWellFormedCorrelationFields() {
    MDC.put("traceId", "0123456789abcdef0123456789abcdef");
    MDC.put("spanId", "0123456789abcdef");
    MDC.put("request_id", "0b6f1c1e-1111-2222-3333-444455556666");
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER)
          .atInfo()
          .addKeyValue("operation", "MY_ADMIN_IDENTITY")
          .addKeyValue("duration_ms", 12L)
          .log("synthetic event");

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .endsWith("\n")
          .contains(
              "\"service\":\"identity-svc\"",
              "\"severity\":\"INFO\"",
              "\"trace_id\":\"0123456789abcdef0123456789abcdef\"",
              "\"span_id\":\"0123456789abcdef\"",
              "\"request_id\":\"0b6f1c1e-1111-2222-3333-444455556666\"",
              "\"operation\":\"MY_ADMIN_IDENTITY\"",
              "\"duration_ms\":12");
    }
  }

  @Test
  void emitsExceptionTypesAndFramesButNoMessages() {
    var root = new IllegalArgumentException("root " + ALL);
    var failure = new IllegalStateException("outer " + ALL, root);
    failure.addSuppressed(new RuntimeException("suppressed " + ALL));
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER).error("synthetic failure", failure);

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .contains(
              "java.lang.IllegalStateException",
              "java.lang.IllegalArgumentException",
              "root_cause_frames")
          .doesNotContain(SENSITIVE)
          .doesNotContain("outer ", "root jwt", "suppressed ");
    }
  }
}
