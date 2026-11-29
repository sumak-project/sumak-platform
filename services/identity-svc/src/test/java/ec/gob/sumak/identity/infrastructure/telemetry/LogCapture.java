package ec.gob.sumak.identity.infrastructure.telemetry;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.StandardEnvironment;

/** Captures real events of one logger and renders them as the console formatter would. */
final class LogCapture implements AutoCloseable {
  private final Logger logger;
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final SanitizedJsonLogFormatter formatter =
      new SanitizedJsonLogFormatter(new StandardEnvironment());

  LogCapture(String name) {
    logger = (Logger) LoggerFactory.getLogger(name);
    appender.start();
    logger.addAppender(appender);
  }

  List<ILoggingEvent> events() {
    return appender.list;
  }

  List<String> lines() {
    return appender.list.stream().map(formatter::format).toList();
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
  }
}
