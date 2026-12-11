package ec.gob.sumak.bffadmin.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** SCRUM-69/188: standard fields only; tokens and exception messages never reach the line. */
class SanitizedLogTest {

  @Test
  void dropsTokensExceptionMessagesAndUnknownKeys() {
    var logger = LoggerFactory.getLogger("synthetic");
    String credential = "synthetic-" + "credential";
    try (var capture = new JsonLogCapture()) {
      MDC.put("account", "SYNTHETIC_ACCOUNT");
      try {
        logger
            .atError()
            .addKeyValue("account", "SYNTHETIC_ACCOUNT")
            .addKeyValue("operation", "synthetic_op")
            .addKeyValue("error_code", "INTERNAL")
            .setCause(new IllegalStateException("synthetic-detail"))
            .log("rejected Bearer {}", credential);
      } finally {
        MDC.remove("account");
      }

      var line = capture.output();
      assertThat(line)
          .contains(
              "\"service\":\"bff-admin\"",
              "\"level\":\"ERROR\"",
              "\"operation\":\"synthetic_op\"",
              "\"error_code\":\"INTERNAL\"",
              "[REDACTED]")
          .contains("IllegalStateException")
          .doesNotContain(credential, "synthetic-detail", "SYNTHETIC_ACCOUNT");
    }
  }
}
