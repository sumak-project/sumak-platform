package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EngagementEvent;
import ec.gob.sumak.engagement.application.port.EngagementStoreException;
import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.engagement.application.port.IdempotencyEntry;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.NewsCatalog;
import ec.gob.sumak.engagement.application.port.NewsRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for unit and gRPC contract tests. */
public final class InMemoryStores {
  public final Map<UUID, NewsArticle> articles = new HashMap<>();
  public final Map<String, IdempotencyEntry> entries = new HashMap<>();
  public final List<EngagementEvent> events = new ArrayList<>();
  public boolean storeDown;
  public int transactions;

  public final NewsRepository repository =
      new NewsRepository() {
        @Override
        public Optional<NewsArticle> findById(UUID id) {
          return Optional.ofNullable(articles.get(id));
        }

        @Override
        public void add(NewsArticle article) {
          if (storeDown) {
            throw new EngagementStoreException(new RuntimeException("down"));
          }
          articles.put(article.id(), article);
        }

        @Override
        public boolean update(NewsArticle article, long expectedRowVersion) {
          var current = articles.get(article.id());
          if (current == null || current.rowVersion() != expectedRowVersion) {
            return false;
          }
          articles.put(article.id(), article);
          return true;
        }
      };

  public final NewsCatalog catalog =
      new NewsCatalog() {
        @Override
        public List<NewsArticle> list(Optional<NewsStatus> status, int limit, int offset) {
          return articles.values().stream()
              .filter(a -> status.isEmpty() || a.status() == status.get())
              .sorted(Comparator.comparing(NewsArticle::updatedAt).reversed())
              .skip(offset)
              .limit(limit)
              .toList();
        }

        @Override
        public Optional<NewsArticle> find(UUID id) {
          if (storeDown) {
            throw new EngagementStoreException(new RuntimeException("down"));
          }
          return Optional.ofNullable(articles.get(id));
        }
      };

  public final EventOutbox outbox = events::add;

  public final IdempotencyStore idempotency =
      new IdempotencyStore() {
        @Override
        public Optional<IdempotencyEntry> find(String scope, String operation, UUID commandId) {
          return Optional.ofNullable(entries.get(scope + operation + commandId));
        }

        @Override
        public boolean register(IdempotencyEntry entry) {
          return entries.putIfAbsent(
                  entry.scopeKey() + entry.operation() + entry.commandId(), entry)
              == null;
        }
      };

  public final UnitOfWork unitOfWork =
      new UnitOfWork() {
        @Override
        public <T> T execute(Supplier<T> work) {
          transactions++;
          return work.get();
        }
      };
}
