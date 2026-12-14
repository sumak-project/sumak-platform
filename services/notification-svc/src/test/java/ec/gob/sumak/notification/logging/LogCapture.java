package ec.gob.sumak.notification.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ec.gob.sumak.logging.SumakJsonEncoder;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.slf4j.LoggerFactory;

/**
 * Test helper: captures everything notification-svc logs, rendered by the same encoder as
 * production (service {@code notification-svc}), so tests assert the emitted JSON and not the call
 * sites.
 */
public final class LogCapture implements AutoCloseable {
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final Logger logger;
  private final Level previousLevel;
  private final boolean previousAdditive;
  private final OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();

  public LogCapture() {
    var context = (LoggerContext) LoggerFactory.getILoggerFactory();
    var encoder = new SumakJsonEncoder();
    encoder.setContext(context);
    encoder.setService("notification-svc");
    encoder.setVersion("test");
    encoder.setEnvironment("dev");
    encoder.start();
    appender.setContext(context);
    appender.setEncoder(encoder);
    appender.setOutputStream(bytes);
    appender.start();
    logger = context.getLogger("ec.gob.sumak.notification");
    previousLevel = logger.getLevel();
    previousAdditive = logger.isAdditive();
    logger.setAdditive(false);
    logger.setLevel(Level.DEBUG);
    logger.addAppender(appender);
  }

  public String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  public List<String> lines() {
    return output().lines().filter(line -> !line.isBlank()).toList();
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    appender.stop();
    logger.setLevel(previousLevel);
    logger.setAdditive(previousAdditive);
  }
}
