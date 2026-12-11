package ec.gob.sumak.config.application.port;

import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.util.List;
import java.util.Optional;

/** Stored revisions and command receipts. It never changes them. */
public interface ConfigurationHistory {
  /**
   * All revisions of a rule, oldest first. Each value is immutable, so two consecutive revisions
   * give the previous value, the new value, the responsible account and the date of a change.
   */
  List<ConfigurationRuleRevision> history(String ruleKey);

  /**
   * The result already returned for this command; empty if it was never applied.
   *
   * @throws IdempotencyConflictException if the command id was used for a different request
   */
  Optional<ConfigurationRuleRevision> replay(PublishConfigurationRuleCommand command);
}
