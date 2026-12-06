package ec.gob.sumak.gateway.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ec.gob.sumak.logging.SumakJsonEncoder;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.slf4j.LoggerFactory;

/** Captures the gateway logs as JSON lines through the shared encoder. */
public final class LogCapture implements AutoCloseable {
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
  private final Logger logger;
  private final Level previous;

  public LogCapture() {
    var context = (LoggerContext) LoggerFactory.getILoggerFactory();
    var encoder = new SumakJsonEncoder();
    encoder.setContext(context);
    encoder.setService("api-gateway");
    encoder.setVersion("test");
    encoder.setEnvironment("dev");
    encoder.start();
    appender.setContext(context);
    appender.setEncoder(encoder);
    appender.setOutputStream(bytes);
    appender.start();
    logger = context.getLogger("ec.gob.sumak.gateway");
    previous = logger.getLevel();
    logger.setLevel(Level.DEBUG);
    logger.addAppender(appender);
  }

  public String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  public List<String> lines() {
    return Arrays.stream(output().split("\n")).filter(line -> !line.isBlank()).toList();
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    logger.setLevel(previous);
    appender.stop();
  }
}
