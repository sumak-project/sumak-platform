package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Deterministic adapter for local use and concurrency validation; no external broker is required.
 */
public final class InMemoryConfigurationPublicationStore
    implements ConfigurationPublicationStore, ConfigurationRevisionQuery {
  private final Map<String, List<ConfigurationRuleRevision>> history = new HashMap<>();
  private final Map<CommandKey, CommandReceipt> receipts = new HashMap<>();
  private final List<ConfigurationRulePublishedEvent> outbox = new ArrayList<>();

  @Override
  public synchronized List<ConfigurationRuleRevision> effectiveAt(
      Set<String> ruleKeys, Instant asOf) {
    Objects.requireNonNull(ruleKeys, "ruleKeys");
    Objects.requireNonNull(asOf, "asOf");
    return history.entrySet().stream()
        .filter(entry -> ruleKeys.isEmpty() || ruleKeys.contains(entry.getKey()))
        .flatMap(entry -> entry.getValue().stream())
        .filter(revision -> revision.isEffectiveAt(asOf))
        .toList();
  }

  @Override
  public synchronized ConfigurationRuleRevision publish(
      PublishConfigurationRuleCommand command, Instant publishedAt) {
    Objects.requireNonNull(command, "command");
    Objects.requireNonNull(publishedAt, "publishedAt");
    var key = new CommandKey(command.scopeKey(), command.commandId());
    var priorReceipt = receipts.get(key);
    if (priorReceipt != null) {
      if (!priorReceipt.requestDigest().equals(command.requestDigest())) {
        throw new IdempotencyConflictException(
            "command key was already used with a different request digest");
      }
      return priorReceipt.result();
    }

    var revisions = history.computeIfAbsent(command.ruleKey(), ignored -> new ArrayList<>());
    long actualVersion =
        revisions.stream().mapToLong(ConfigurationRuleRevision::version).max().orElse(0);
    if (actualVersion != command.expectedVersion()) {
      throw new StaleConfigurationVersionException(
          command.ruleKey(), command.expectedVersion(), actualVersion);
    }

    var published =
        new ConfigurationRuleRevision(
            command.revisionId(),
            command.ruleKey(),
            actualVersion + 1,
            command.value(),
            ConfigurationRuleStatus.PUBLISHED,
            command.effectiveFrom(),
            null,
            command.actorRef(),
            publishedAt);
    revisions.replaceAll(
        revision ->
            revision.status() == ConfigurationRuleStatus.PUBLISHED
                ? revision.supersededAt(command.effectiveFrom())
                : revision);
    revisions.add(published);
    outbox.add(
        new ConfigurationRulePublishedEvent(
            UUID.randomUUID(),
            published.revisionId(),
            published.ruleKey(),
            published.version(),
            publishedAt));
    receipts.put(key, new CommandReceipt(command.requestDigest(), published));
    return published;
  }

  public synchronized Optional<ConfigurationRuleRevision> current(String ruleKey) {
    return List.copyOf(history.getOrDefault(ruleKey, List.of())).stream()
        .filter(revision -> revision.status() == ConfigurationRuleStatus.PUBLISHED)
        .findFirst();
  }

  public synchronized List<ConfigurationRuleRevision> history(String ruleKey) {
    return List.copyOf(history.getOrDefault(ruleKey, List.of()));
  }

  public synchronized List<ConfigurationRulePublishedEvent> outboxEvents() {
    return List.copyOf(outbox);
  }

  private record CommandKey(String scopeKey, UUID commandId) {}

  private record CommandReceipt(String requestDigest, ConfigurationRuleRevision result) {}

  public record ConfigurationRulePublishedEvent(
      UUID eventId, UUID revisionId, String ruleKey, long version, Instant occurredAt) {}
}
