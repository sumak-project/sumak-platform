package ec.gob.sumak.identity.infrastructure.config;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Deployment environment carried by every event and used in its topic ({@code dev|qa|prod}). */
public final class EventEnvironment {
  private static final Logger LOG = LoggerFactory.getLogger(EventEnvironment.class);

  private EventEnvironment() {}

  /**
   * Maps {@code SUMAK_ENVIRONMENT} to the contract enum. Blank or {@code unknown} falls back to
   * {@code dev} with a warning; {@code local} is {@code dev}; any other value fails fast.
   */
  public static String resolve(String configured) {
    var value = configured == null ? "" : configured.strip().toLowerCase(Locale.ROOT);
    switch (value) {
      case "dev", "qa", "prod":
        return value;
      case "local":
        return "dev";
      case "", "unknown":
        LOG.atWarn()
            .addKeyValue("operation", "identity.events.environment")
            .log("environment is not configured, events use dev");
        return "dev";
      default:
        throw new IllegalArgumentException("environment must be dev, qa or prod");
    }
  }

  /**
   * Kafka topic shared by the identity facts: {@code {environment}.sumak.identity.restricted.v1}.
   */
  public static String identityTopic(String environment) {
    return environment + ".sumak.identity.restricted.v1";
  }
}
