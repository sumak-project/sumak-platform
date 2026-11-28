package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.time.Clock;
import java.util.Objects;

public final class PublishConfigurationRuleService {
  private final ConfigurationPublicationStore store;
  private final Clock clock;

  public PublishConfigurationRuleService(ConfigurationPublicationStore store, Clock clock) {
    this.store = Objects.requireNonNull(store, "store");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public ConfigurationRuleRevision publish(PublishConfigurationRuleCommand command) {
    return store.publish(Objects.requireNonNull(command, "command"), clock.instant());
  }
}
