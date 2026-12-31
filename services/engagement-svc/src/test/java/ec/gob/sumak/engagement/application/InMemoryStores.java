package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EngagementEvent;
import ec.gob.sumak.engagement.application.port.EngagementStoreException;
import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.engagement.application.port.IdempotencyEntry;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.MeetingAttendance;
import ec.gob.sumak.engagement.application.port.MeetingCatalog;
import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.application.port.NewsCatalog;
import ec.gob.sumak.engagement.application.port.NewsRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** In-memory ports for unit and gRPC contract tests. */
public final class InMemoryStores {
  public final Map<UUID, NewsArticle> articles = new HashMap<>();
  public final Map<UUID, Meeting> meetings = new HashMap<>();
  public final Set<String> attendees = new java.util.HashSet<>();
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

  public final MeetingRepository meetingRepository =
      new MeetingRepository() {
        @Override
        public Optional<Meeting> findById(UUID id) {
          return Optional.ofNullable(meetings.get(id));
        }

        @Override
        public void add(Meeting meeting) {
          if (storeDown) {
            throw new EngagementStoreException(new RuntimeException("down"));
          }
          meetings.put(meeting.id(), meeting);
        }

        @Override
        public boolean update(Meeting meeting, long expectedRowVersion) {
          var current = meetings.get(meeting.id());
          if (current == null || current.rowVersion() != expectedRowVersion) {
            return false;
          }
          // The attendance count belongs to the attendance store, not to a content change.
          meetings.put(meeting.id(), withCount(meeting, current.attendanceCount()));
          return true;
        }
      };

  public final MeetingCatalog meetingCatalog =
      new MeetingCatalog() {
        @Override
        public List<Meeting> list(Optional<MeetingStatus> status, int limit, int offset) {
          return meetings.values().stream()
              .filter(m -> status.isEmpty() || m.status() == status.get())
              .sorted(Comparator.comparing((Meeting m) -> m.content().scheduledAt()).reversed())
              .skip(offset)
              .limit(limit)
              .toList();
        }

        @Override
        public List<Meeting> listPublished(Instant now, int limit, int offset) {
          var published =
              meetings.values().stream().filter(m -> m.status() == MeetingStatus.PUBLISHED);
          var all = published.toList();
          var upcoming =
              all.stream()
                  .filter(m -> !m.content().scheduledAt().isBefore(now))
                  .sorted(Comparator.comparing((Meeting m) -> m.content().scheduledAt()));
          var past =
              all.stream()
                  .filter(m -> m.content().scheduledAt().isBefore(now))
                  .sorted(
                      Comparator.comparing((Meeting m) -> m.content().scheduledAt()).reversed());
          return java.util.stream.Stream.concat(upcoming, past).skip(offset).limit(limit).toList();
        }

        @Override
        public Optional<Meeting> find(UUID id) {
          return Optional.ofNullable(meetings.get(id));
        }

        @Override
        public Set<UUID> attendedBy(UUID attendee, Collection<UUID> meetingIds) {
          return meetingIds.stream()
              .filter(id -> attendees.contains(id + ":" + attendee))
              .collect(Collectors.toSet());
        }
      };

  public final MeetingAttendance attendance =
      (meetingId, attendee, at) -> {
        if (!attendees.add(meetingId + ":" + attendee)) {
          return false;
        }
        var current = meetings.get(meetingId);
        meetings.put(meetingId, withCount(current, current.attendanceCount() + 1));
        return true;
      };

  private static Meeting withCount(Meeting m, int count) {
    return Meeting.restore(
        m.id(),
        m.content(),
        m.acta().orElse(null),
        m.actaPublishedAt().orElse(null),
        m.status(),
        m.publishedAt().orElse(null),
        m.createdAt(),
        m.updatedAt(),
        count,
        m.rowVersion());
  }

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
