package ec.gob.sumak.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.encoder.LayoutWrappingEncoder;

/** Logback encoder wrapping {@link SumakJsonLayout}; use it from any appender in logback.xml. */
public class SumakJsonEncoder extends LayoutWrappingEncoder<ILoggingEvent> {
  private final SumakJsonLayout jsonLayout = new SumakJsonLayout();

  public SumakJsonEncoder() {
    setLayout(jsonLayout);
  }

  public void setService(String service) {
    jsonLayout.setService(service);
  }

  public void setVersion(String version) {
    jsonLayout.setVersion(version);
  }

  public void setEnvironment(String environment) {
    jsonLayout.setEnvironment(environment);
  }

  public void setUrna(boolean urna) {
    jsonLayout.setUrna(urna);
  }

  @Override
  public void start() {
    jsonLayout.setContext(getContext());
    jsonLayout.start();
    super.start();
  }
}
