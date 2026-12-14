package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.InboxStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code markNotificationRead}: owner only and idempotent by nature (reading twice keeps the first
 * read instant), so the injected {@link Policy} may retry. A notification of another recipient is
 * reported as not found, never as forbidden, so existence is not disclosed.
 */
public final class MarkReadService {
  private static final Logger LOG = LoggerFactory.getLogger(MarkReadService.class);
  private static final String OPERATION = "mark_notification_read";

  private final UnitOfWork unitOfWork;
  private final InboxStore inbox;
  private final Policy writePolicy;
  private final Clock clock;
  private final NotificationEventRecorder events;

  public MarkReadService(UnitOfWork unitOfWork, InboxStore inbox, Policy writePolicy, Clock clock) {
    this(unitOfWork, inbox, writePolicy, clock, null);
  }

  /** With a recorder, the first read also appends NotificationRead in the same transaction. */
  public MarkReadService(
      UnitOfWork unitOfWork,
      InboxStore inbox,
      Policy writePolicy,
      Clock clock,
      NotificationEventRecorder events) {
    this.unitOfWork = unitOfWork;
    this.inbox = inbox;
    this.writePolicy = writePolicy;
    this.clock = clock;
    this.events = events;
  }

  /**
   * @return the instant of the first read
   */
  public Instant markRead(UUID recipientRef, UUID notificationId) {
    long started = System.nanoTime();
    LOG.atDebug().addKeyValue("operation", OPERATION).log("Mark read started");
    try {
      Instant readAt =
          writePolicy.execute(
              () -> unitOfWork.inTransaction(() -> apply(recipientRef, notificationId)));
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification marked read notification_id={}", notificationId);
      return readAt;
    } catch (NotificationNotFoundException missing) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "NOTIFICATION_NOT_FOUND")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification not found for the recipient");
      throw missing;
    } catch (CircuitOpenException open) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CIRCUIT_OPEN")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification store circuit is open");
      throw new NotificationUnavailableException(open);
    } catch (ResilienceException | NotificationStoreException | StaleNotificationException failed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
  }

  private Instant apply(UUID recipientRef, UUID notificationId) {
    var current =
        inbox
            .lockById(notificationId)
            .filter(found -> found.belongsTo(recipientRef))
            .orElseThrow(NotificationNotFoundException::new);
    if (current.isRead()) {
      return current.readAt();
    }
    var next = current.markRead(clock.instant());
    inbox.update(next, current.rowVersion());
    if (events != null) {
      events.read(next.id(), next.recipientRef(), next.readAt(), next.rowVersion());
    }
    return next.readAt();
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
