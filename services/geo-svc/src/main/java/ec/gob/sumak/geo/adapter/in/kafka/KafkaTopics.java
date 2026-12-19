package ec.gob.sumak.geo.adapter.in.kafka;

import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Consumer topics: {@code {env}.} plus the address of {@code incident-v1.asyncapi.yaml}. */
public record KafkaTopics(String environment, String source, String deadLetter) {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaTopics.class);
  private static final Set<String> ENVIRONMENTS = Set.of("dev", "qa", "prod");

  public static KafkaTopics forEnvironment(String label) {
    String environment = label == null ? "dev" : label.toLowerCase(Locale.ROOT);
    if (!ENVIRONMENTS.contains(environment)) {
      LOG.atWarn()
          .addKeyValue("operation", "kafka_topics")
          .log("Environment label is not dev, qa or prod; using dev topics");
      environment = "dev";
    }
    return new KafkaTopics(
        environment,
        environment + ".sumak.incident.incident-reported.v1",
        environment + ".sumak.geo.incident-reported.dlq.v1");
  }
}
