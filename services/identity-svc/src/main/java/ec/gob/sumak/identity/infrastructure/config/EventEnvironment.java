package ec.gob.sumak.identity.infrastructure.config;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Deployment environment carried by every event and used in its topic ({@code dev|qa|prod}). */
public final class EventEnvironment {
  private static final Logger LOG = LoggerFactory.getLogger(EventEnvironment.class);

  private EventEnvironment() {}

  /**
   * Maps {@code SUMAK_ENVIRONMENT} to the contract enum {@code dev|qa|prod}. {@code local} is
   * {@code dev}; blank or any other label (for example {@code e2e}, {@code unknown}) falls back to
   * {@code dev} with a warning, because the contract has no other value and a non-deployed stack
   * must still start. QA and PROD set their own value.
   */
  public static String resolve(String configured) {
    var value = configured == null ? "" : configured.strip().toLowerCase(Locale.ROOT);
    switch (value) {
      case "dev", "qa", "prod":
        return value;
      case "local":
        return "dev";
      default:
        LOG.atWarn()
            .addKeyValue("operation", "identity.events.environment")
            .log("environment is not dev, qa or prod; events use dev");
        return "dev";
    }
  }
}
