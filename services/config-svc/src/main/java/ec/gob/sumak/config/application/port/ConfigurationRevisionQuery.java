package ec.gob.sumak.config.application.port;

import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Read side of the revision history. It never changes a revision. */
public interface ConfigurationRevisionQuery {
  /**
   * The revision in force at {@code asOf} for each requested key, at most one per key. An empty set
   * of keys means every key. Keys without a revision in force are absent. Order is unspecified.
   */
  List<ConfigurationRuleRevision> effectiveAt(Set<String> ruleKeys, Instant asOf);
}
