package ec.gob.sumak.notification.application;

import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The three contract environments; any other label (for example LOCAL) maps to dev. */
public final class DeploymentEnvironment {
  private static final Logger LOG = LoggerFactory.getLogger(DeploymentEnvironment.class);
  private static final Set<String> KNOWN = Set.of("dev", "qa", "prod");

  private DeploymentEnvironment() {}

  public static String normalize(String label) {
    String environment = label == null ? "dev" : label.toLowerCase(Locale.ROOT);
    if (!KNOWN.contains(environment)) {
      LOG.atWarn()
          .addKeyValue("operation", "deployment_environment")
          .log("Environment label is not dev, qa or prod; using dev");
      return "dev";
    }
    return environment;
  }
}
