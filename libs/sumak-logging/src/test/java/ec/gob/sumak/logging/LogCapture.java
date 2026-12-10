package ec.gob.sumak.logging;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.OutputStreamAppender;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.slf4j.LoggerFactory;

/** Test helper: a logger writing through SumakJsonEncoder into memory. */
final class LogCapture implements AutoCloseable {
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final Logger logger;
  private final OutputStreamAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
      new OutputStreamAppender<>();

  LogCapture(String name, boolean urna) {
    LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
    SumakJsonEncoder encoder = new SumakJsonEncoder();
    encoder.setContext(context);
    encoder.setService("test-svc");
    encoder.setVersion("1.2.3");
    encoder.setEnvironment("dev");
    encoder.setUrna(urna);
    encoder.start();
    appender.setContext(context);
    appender.setEncoder(encoder);
    appender.setOutputStream(bytes);
    appender.start();
    logger = context.getLogger(name);
    logger.setAdditive(false);
    logger.setLevel(ch.qos.logback.classic.Level.TRACE);
    logger.addAppender(appender);
  }

  Logger logger() {
    return logger;
  }

  String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    appender.stop();
  }
}
