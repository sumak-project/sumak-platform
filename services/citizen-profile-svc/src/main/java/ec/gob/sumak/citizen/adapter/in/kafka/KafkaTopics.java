package ec.gob.sumak.citizen.adapter.in.kafka;

import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Topic names of the contract (ADR-0011): the identity facts share {@code
 * {env}.sumak.identity.restricted.v1}; the consumer dead-letter topic is {@code
 * {env}.sumak.citizen-profile.dlq.v1} (docs/11_Contratos/01).
 */
public record KafkaTopics(String environment, String source, String deadLetter) {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaTopics.class);
  private static final Set<String> ENVIRONMENTS = Set.of("dev", "qa", "prod");

  /** Any label outside dev/qa/prod (for example LOCAL) maps to dev, as identity-svc does. */
  public static KafkaTopics forEnvironment(String label) {
    String environment = label == null ? "dev" : label.toLowerCase(java.util.Locale.ROOT);
    if (!ENVIRONMENTS.contains(environment)) {
      LOG.atWarn()
          .addKeyValue("operation", "kafka_topics")
          .log("Environment label is not dev, qa or prod; using dev topics");
      environment = "dev";
    }
    return new KafkaTopics(
        environment,
        environment + ".sumak.identity.restricted.v1",
        environment + ".sumak.citizen-profile.dlq.v1");
  }
}
