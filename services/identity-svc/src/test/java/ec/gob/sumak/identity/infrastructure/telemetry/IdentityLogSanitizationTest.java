package ec.gob.sumak.identity.infrastructure.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.logging.LogSanitizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * SCRUM-70 / SCRUM-185 security gate: secrets and PII never reach a line written by the shared
 * {@code SumakJsonEncoder}. Synthetic data; secret-like values are assembled at runtime.
 */
class IdentityLogSanitizationTest {

  private static final String LOGGER = "identity.test.redaction";
  // Assembled so the repository secret scan does not read this synthetic value as a real token.
  private static final String JWT =
      String.join(
          ".", "eyJhbGciOiJSUzI1NiJ9", "eyJzdWIiOiJzeW50aGV0aWMifQ", "c3ludGhldGljLXNpZ25hdHVyZQ");
  private static final String SUBJECT = "synthetic-subject-42";
  private static final String[] SENSITIVE = {
    JWT, "opaque-bearer-abc123", "Sup3r-Secret!", "1710034065", "deadbeefsignature", "AKIASYNTHETIC"
  };
  // Not recognisable by pattern, so it must only ever travel in exception messages, which the
  // encoder drops.
  private static final String UNMATCHABLE = "ana.synthetic@example.org subject=" + SUBJECT;
  private static final String ALL =
      "jwt "
          + JWT
          + " Authorization: Bearer opaque-bearer-abc123 password=Sup3r-Secret! cedula 1710034065"
          + " url https://bucket.example.org/k?X-Amz-Credential=AKIASYNTHETIC&X-Amz-Signature="
          + "deadbeefsignature";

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
        "ballot=synthetic-choice-9 | synthetic-choice-9"
      })
  void redactsRecognisableValuesInTheMessage(String message, String secret) {
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER).error(message);

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .contains(LogSanitizer.MASK)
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
    MDC.put("request_id", "ana.synthetic@example.org");
    MDC.put("traceId", "not a trace id " + SUBJECT);
    MDC.put("correlation_id", "bad value with spaces");
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER)
          .atWarn()
          .addKeyValue("subject", SUBJECT)
          .addKeyValue("token", JWT)
          .addKeyValue("outcome", SUBJECT)
          .addKeyValue("operation", "ana.synthetic@example.org")
          .addKeyValue("error_code", ALL)
          .addKeyValue("duration_ms", "deadbeefsignature")
          .log("synthetic event");

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .contains("\"message\":\"synthetic event\"")
          .doesNotContain(SENSITIVE)
          .doesNotContain(SUBJECT, "ana.synthetic", "deadbeefsignature")
          .doesNotContain(
              "trace_id",
              "span_id",
              "request_id",
              "correlation_id",
              "\"operation\"",
              "\"outcome\"",
              "error_code",
              "duration_ms");
    }
  }

  @Test
  void keepsWellFormedCorrelationFields() {
    MDC.put("traceId", "0123456789abcdef0123456789abcdef");
    MDC.put("spanId", "0123456789abcdef");
    MDC.put("correlation_id", "0b6f1c1e-1111-2222-3333-444455556666");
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
              "\"level\":\"INFO\"",
              "\"timestamp\":\"",
              "\"trace_id\":\"0123456789abcdef0123456789abcdef\"",
              "\"span_id\":\"0123456789abcdef\"",
              "\"correlation_id\":\"0b6f1c1e-1111-2222-3333-444455556666\"",
              "\"operation\":\"MY_ADMIN_IDENTITY\"",
              "\"duration_ms\":\"12\"")
          .doesNotContain("timestamp_utc", "severity", "request_id");
    }
  }

  @Test
  void emitsExceptionTypesAndFramesButNoMessages() {
    var root = new IllegalArgumentException("root " + ALL + UNMATCHABLE);
    var failure = new IllegalStateException("outer " + ALL + UNMATCHABLE, root);
    failure.addSuppressed(new RuntimeException("suppressed " + ALL + UNMATCHABLE));
    try (var capture = new LogCapture(LOGGER)) {
      LoggerFactory.getLogger(LOGGER).error("synthetic failure", failure);

      assertThat(capture.lines())
          .singleElement()
          .asString()
          .contains(
              "java.lang.IllegalStateException",
              "java.lang.IllegalArgumentException",
              "[exception=")
          .doesNotContain(SENSITIVE)
          .doesNotContain(SUBJECT, "ana.synthetic", "root_cause_frames")
          .doesNotContain("outer ", "root jwt", "suppressed ");
    }
  }
}
