package ec.gob.sumak.identity.infrastructure.telemetry;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ec.gob.sumak.logging.SumakJsonLayout;
import java.util.List;
import org.slf4j.LoggerFactory;

/** Captures real events of one logger and renders them as the console encoder does. */
final class LogCapture implements AutoCloseable {
  private final Logger logger;
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final SumakJsonLayout layout = new SumakJsonLayout();

  LogCapture(String name) {
    logger = (Logger) LoggerFactory.getLogger(name);
    // Same encoder as logback.xml, with a fixed version and environment for assertions.
    layout.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
    layout.setService("identity-svc");
    layout.setVersion("test");
    layout.setEnvironment("test");
    layout.start();
    appender.start();
    logger.addAppender(appender);
  }

  List<ILoggingEvent> events() {
    return appender.list;
  }

  List<String> lines() {
    return appender.list.stream().map(layout::doLayout).toList();
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
  }
}
