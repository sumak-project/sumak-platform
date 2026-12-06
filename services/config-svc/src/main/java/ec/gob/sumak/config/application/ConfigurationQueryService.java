package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Effective-date queries behind {@code Configuration} and {@code GetEffectiveRule}. */
public final class ConfigurationQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(ConfigurationQueryService.class);
  private static final int MAX_KEY_LENGTH = 100;

  private final ConfigurationRevisionQuery revisions;
  private final Clock clock;

  public ConfigurationQueryService(ConfigurationRevisionQuery revisions, Clock clock) {
    this.revisions = Objects.requireNonNull(revisions, "revisions");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * Revisions in force at {@code asOf}, ordered by key.
   *
   * @param ruleKeys keys to read; null or empty reads every key
   * @param asOf instant of interest; null means now
   */
  public List<ConfigurationRuleRevision> configuration(Collection<String> ruleKeys, Instant asOf) {
    var keys = new LinkedHashSet<String>();
    if (ruleKeys != null) {
      ruleKeys.forEach(key -> keys.add(requireKey(key, "key")));
    }
    var instant = asOf == null ? clock.instant() : asOf;
    var found =
        revisions.effectiveAt(Set.copyOf(keys), storePrecision(instant)).stream()
            .sorted(Comparator.comparing(ConfigurationRuleRevision::ruleKey))
            .toList();
    LOG.atDebug()
        .addKeyValue("operation", "read_configuration")
        .log("configuration read: {} requested keys, {} in force", keys.size(), found.size());
    return found;
  }

  /** The revision of one rule in force at {@code asOf}; empty if there is none. */
  public Optional<ConfigurationRuleRevision> effectiveRule(String ruleCode, Instant asOf) {
    var key = requireKey(ruleCode, "ruleCode");
    Objects.requireNonNull(asOf, "asOf");
    var found = revisions.effectiveAt(Set.of(key), storePrecision(asOf)).stream().findFirst();
    LOG.atDebug()
        .addKeyValue("operation", "read_effective_rule")
        .log("effective rule {} {}", key, found.isPresent() ? "found" : "not in force");
    return found;
  }

  private static String requireKey(String key, String field) {
    if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
      throw new IllegalArgumentException(
          field + " must not be blank or exceed " + MAX_KEY_LENGTH + " characters");
    }
    return key;
  }

  /** Rounds down, which preserves comparisons against the stored interval bounds. */
  private static Instant storePrecision(Instant instant) {
    return instant.truncatedTo(ChronoUnit.MICROS);
  }
}
