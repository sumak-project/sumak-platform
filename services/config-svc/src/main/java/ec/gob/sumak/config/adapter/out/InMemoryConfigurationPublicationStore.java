package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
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
import java.util.UUID;

/**
 * Deterministic adapter for local use and concurrency validation; no external broker is required.
 */
public final class InMemoryConfigurationPublicationStore implements ConfigurationPublicationStore {
  private final Map<String, List<ConfigurationRuleRevision>> history = new HashMap<>();
  private final Map<UUID, CommandReceipt> receipts = new HashMap<>();
  private final List<ConfigurationRulePublishedEvent> outbox = new ArrayList<>();

  @Override
  public synchronized ConfigurationRuleRevision publish(
      PublishConfigurationRuleCommand command, Instant publishedAt) {
    Objects.requireNonNull(command, "command");
    Objects.requireNonNull(publishedAt, "publishedAt");
    var priorReceipt = receipts.get(command.commandId());
    if (priorReceipt != null) {
      if (!priorReceipt.command().equals(command)) {
        throw new IllegalArgumentException("commandId was already used with different input");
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

    for (int index = 0; index < revisions.size(); index++) {
      var revision = revisions.get(index);
      if (revision.status() == ConfigurationRuleStatus.PUBLISHED) {
        revisions.set(
            index,
            new ConfigurationRuleRevision(
                revision.revisionId(),
                revision.ruleKey(),
                revision.version(),
                ConfigurationRuleStatus.SUPERSEDED,
                revision.effectiveFrom(),
                revision.publishedAt()));
      }
    }

    var published =
        new ConfigurationRuleRevision(
            command.revisionId(),
            command.ruleKey(),
            actualVersion + 1,
            ConfigurationRuleStatus.PUBLISHED,
            command.effectiveFrom(),
            publishedAt);
    revisions.add(published);
    outbox.add(
        new ConfigurationRulePublishedEvent(
            UUID.randomUUID(),
            published.revisionId(),
            published.ruleKey(),
            published.version(),
            publishedAt));
    receipts.put(command.commandId(), new CommandReceipt(command, published));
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

  private record CommandReceipt(
      PublishConfigurationRuleCommand command, ConfigurationRuleRevision result) {}

  public record ConfigurationRulePublishedEvent(
      UUID eventId, UUID revisionId, String ruleKey, long version, Instant occurredAt) {}
}
