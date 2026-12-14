package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.InboxStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads of the recipient's inbox ({@code myNotifications}, {@code CountUnread}). Reads are
 * idempotent, so the injected {@link Policy} (retry, circuit breaker, per-attempt timeout) may
 * retry them. Logs carry counts and durations only.
 */
public final class InboxQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(InboxQueryService.class);
  public static final int DEFAULT_PAGE = 20;
  public static final int MAX_PAGE = 50;

  private final InboxStore inbox;
  private final Policy readPolicy;
  private final Clock clock;

  public InboxQueryService(InboxStore inbox, Policy readPolicy, Clock clock) {
    this.inbox = inbox;
    this.readPolicy = readPolicy;
    this.clock = clock;
  }

  /**
   * @param first page size; 0 means the default; @param after opaque cursor or empty
   */
  public NotificationPage myNotifications(
      UUID recipientRef, boolean unreadOnly, int first, String after) {
    if (first < 0 || first > MAX_PAGE) {
      throw new IllegalArgumentException("first is out of range");
    }
    int size = first == 0 ? DEFAULT_PAGE : first;
    var position = after == null || after.isEmpty() ? null : PageCursor.decode(after);
    return guarded(
        "my_notifications",
        () -> {
          // One extra row tells whether another page exists without a second query.
          List<InboxStore.Entry> rows = inbox.list(recipientRef, unreadOnly, position, size + 1);
          boolean more = rows.size() > size;
          List<InboxStore.Entry> page = more ? rows.subList(0, size) : rows;
          String next = "";
          if (more) {
            var last = page.get(page.size() - 1).notification();
            next = PageCursor.encode(new InboxStore.Position(last.createdAt(), last.id()));
          }
          long unread = inbox.countUnread(recipientRef);
          LOG.atDebug()
              .addKeyValue("operation", "my_notifications")
              .log("Inbox page rows={} more={}", page.size(), more);
          return new NotificationPage(List.copyOf(page), unread, next, clock.instant());
        });
  }

  public long countUnread(UUID recipientRef) {
    return guarded("count_unread", () -> inbox.countUnread(recipientRef));
  }

  private <T> T guarded(String operation, Supplier<T> read) {
    long started = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", operation).log("Inbox read started");
    try {
      T result = readPolicy.execute(read);
      LOG.atInfo()
          .addKeyValue("operation", operation)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Inbox read completed");
      return result;
    } catch (CircuitOpenException open) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "CIRCUIT_OPEN")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification store circuit is open");
      throw new NotificationUnavailableException(open);
    } catch (ResilienceException | NotificationStoreException failed) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
