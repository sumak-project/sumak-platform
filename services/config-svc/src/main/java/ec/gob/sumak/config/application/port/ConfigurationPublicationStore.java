package ec.gob.sumak.config.application.port;

import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.time.Instant;

/**
 * Atomically publishes one revision, supersedes the prior revision and appends its outbox event.
 */
public interface ConfigurationPublicationStore {
  ConfigurationRuleRevision publish(PublishConfigurationRuleCommand command, Instant publishedAt);
}
