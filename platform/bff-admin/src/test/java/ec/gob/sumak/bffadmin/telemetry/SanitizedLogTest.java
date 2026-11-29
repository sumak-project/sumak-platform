package ec.gob.sumak.bffadmin.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** SCRUM-69: tokens and exception messages never reach the log line. */
class SanitizedLogTest {

  @Test
  void dropsTokensExceptionMessagesAndUnknownKeys() {
    Logger logger = new LoggerContext().getLogger("synthetic");
    var event =
        new LoggingEvent(
            "synthetic",
            logger,
            Level.ERROR,
            "rejected Bearer synthetic-credential",
            new IllegalStateException("synthetic-detail"),
            null);
    event.addKeyValuePair(new org.slf4j.event.KeyValuePair("account", "SYNTHETIC_ACCOUNT"));
    event.addKeyValuePair(new org.slf4j.event.KeyValuePair("outcome", "INTERNAL"));

    var line = new SanitizedJsonLogFormatter(new MockEnvironment()).format(event);

    assertThat(line)
        .contains("\"service\":\"bff-admin\"", "\"outcome\":\"INTERNAL\"", "[REDACTED]")
        .contains("java.lang.IllegalStateException")
        .doesNotContain("synthetic-credential", "synthetic-detail", "SYNTHETIC_ACCOUNT");
  }
}
