package ec.gob.sumak.bffadmin.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ec.gob.sumak.logging.SumakJsonEncoder;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.slf4j.LoggerFactory;

/**
 * Captures INFO of all loggers and DEBUG of SUMAK code through the shared JSON encoder, configured
 * as in logback.xml.
 */
public final class JsonLogCapture implements AutoCloseable {
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
  private final Logger root;
  private final Level previous;
  private final Logger app;
  private final Level previousApp;

  public JsonLogCapture() {
    var context = (LoggerContext) LoggerFactory.getILoggerFactory();
    var encoder = new SumakJsonEncoder();
    encoder.setContext(context);
    encoder.setService("bff-admin");
    encoder.setVersion("test");
    encoder.setEnvironment("dev");
    encoder.start();
    appender.setContext(context);
    appender.setEncoder(encoder);
    appender.setOutputStream(bytes);
    appender.start();
    root = context.getLogger(Logger.ROOT_LOGGER_NAME);
    previous = root.getLevel();
    app = context.getLogger("ec.gob.sumak");
    previousApp = app.getLevel();
    root.setLevel(Level.INFO);
    app.setLevel(Level.DEBUG);
    root.addAppender(appender);
  }

  public String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  @Override
  public void close() {
    root.detachAppender(appender);
    root.setLevel(previous);
    app.setLevel(previousApp);
    appender.stop();
  }
}
