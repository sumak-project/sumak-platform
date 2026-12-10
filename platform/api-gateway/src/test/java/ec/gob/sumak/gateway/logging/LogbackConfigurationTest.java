package ec.gob.sumak.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.ConsoleAppender;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** The shipped logback.xml produces the standard JSON with the gateway identity. */
class LogbackConfigurationTest {

  @Test
  void shippedConfigurationEmitsOneJsonLinePerEventWithTheServiceIdentity() throws Exception {
    String line;
    var context = new LoggerContext();
    try {
      var configurator = new JoranConfigurator();
      configurator.setContext(context);
      configurator.doConfigure(getClass().getResource("/logback.xml"));
      // The shipped appender and encoder; only the console write is skipped.
      @SuppressWarnings("unchecked")
      var console = (ConsoleAppender<ILoggingEvent>) context.getLogger("ROOT").getAppender("JSON");
      var logger = context.getLogger("ec.gob.sumak.gateway.Probe");
      assertThat(logger.isDebugEnabled()).isFalse();
      MDC.put("correlation_id", "config-corr-12345");
      var event = new LoggingEvent(Logger.class.getName(), logger, Level.INFO, "probe", null, null);
      event.setMDCPropertyMap(MDC.getCopyOfContextMap());
      line = new String(console.getEncoder().encode(event), StandardCharsets.UTF_8);
    } finally {
      MDC.remove("correlation_id");
      context.stop();
    }

    assertThat(line.strip())
        .startsWith("{\"timestamp\":\"")
        .contains(
            "\"level\":\"INFO\"",
            "\"service\":\"api-gateway\"",
            "\"version\":\"unknown\"",
            "\"environment\":\"dev\"",
            "\"message\":\"probe\"",
            "\"correlation_id\":\"config-corr-12345\"");
  }
}
