package ec.gob.sumak.incident.adapter;

import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Real topic names: {@code {env}.} plus the AsyncAPI address, the same rule as {@code geo-svc}. The
 * environment comes from {@code SUMAK_ENV}.
 */
public final class IncidentTopics {
  private static final Logger LOG = LoggerFactory.getLogger(IncidentTopics.class);
  private static final Set<String> ENVIRONMENTS = Set.of("dev", "qa", "prod");

  private IncidentTopics() {}

  public static String qualify(String environment, String address) {
    if (address == null || address.isBlank()) {
      throw new IllegalArgumentException("a topic name is required");
    }
    String label = environment == null ? "dev" : environment.toLowerCase(Locale.ROOT);
    if (!ENVIRONMENTS.contains(label)) {
      LOG.atWarn()
          .addKeyValue("operation", "kafka_topics")
          .log("Environment label is not dev, qa or prod; using dev topics");
      label = "dev";
    }
    String topic = label + "." + address.strip();
    LOG.atDebug().addKeyValue("operation", "kafka_topics").log("Topic resolved topic={}", topic);
    return topic;
  }
}
