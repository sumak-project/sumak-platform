package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.time.Clock;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class PublishConfigurationRuleService {
  private static final Logger LOG = LoggerFactory.getLogger(PublishConfigurationRuleService.class);

  private final ConfigurationPublicationStore store;
  private final Clock clock;

  public PublishConfigurationRuleService(ConfigurationPublicationStore store, Clock clock) {
    this.store = Objects.requireNonNull(store, "store");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public ConfigurationRuleRevision publish(PublishConfigurationRuleCommand command) {
    Objects.requireNonNull(command, "command");
    long started = System.nanoTime();
    var revision = store.publish(command, clock.instant());
    LOG.atInfo()
        .addKeyValue("operation", "publish_configuration_rule")
        .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
        .log("rule {} published as version {}", revision.ruleKey(), revision.version());
    return revision;
  }
}
