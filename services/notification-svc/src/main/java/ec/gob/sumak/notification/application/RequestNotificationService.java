package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.IdempotencyStore;
import ec.gob.sumak.notification.application.port.InboxStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.notification.domain.InboxNotification;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code requestTransactionalNotification}: creates one in-app inbox notification from an approved
 * template. Idempotent by command id (same digest returns the stored result, another digest is a
 * conflict) and by recipient, event and template. Effect and idempotency record commit in one
 * transaction. The injected {@link Policy} (timeout, circuit breaker, retry) is allowed to retry
 * because the command id makes the write idempotent. Logs carry ids and outcomes only: never
 * variable values, recipient or event references.
 */
public final class RequestNotificationService {
  private static final Logger LOG = LoggerFactory.getLogger(RequestNotificationService.class);
  private static final String OPERATION = "request_notification";
  static final String CHANNEL = "IN_APP";
  static final String LANGUAGE = "es";

  private final UnitOfWork unitOfWork;
  private final InboxStore inbox;
  private final IdempotencyStore idempotency;
  private final Policy writePolicy;
  private final Clock clock;
  private final NotificationEventRecorder events;

  public RequestNotificationService(
      UnitOfWork unitOfWork,
      InboxStore inbox,
      IdempotencyStore idempotency,
      Policy writePolicy,
      Clock clock) {
    this(unitOfWork, inbox, idempotency, writePolicy, clock, null);
  }

  /** With a recorder, every newly stored notification also appends NotificationCreated. */
  public RequestNotificationService(
      UnitOfWork unitOfWork,
      InboxStore inbox,
      IdempotencyStore idempotency,
      Policy writePolicy,
      Clock clock,
      NotificationEventRecorder events) {
    this.unitOfWork = unitOfWork;
    this.inbox = inbox;
    this.idempotency = idempotency;
    this.writePolicy = writePolicy;
    this.clock = clock;
    this.events = events;
  }

  /**
   * @param scopeKey opaque actor/service scope of the idempotency key
   */
  public RequestOutcome request(String scopeKey, RequestNotificationCommand command) {
    long started = System.nanoTime();
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("Notification request received template_code={}", command.templateCode());
    try {
      RequestOutcome outcome = writePolicy.execute(() -> attempt(scopeKey, command));
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log(
              "Notification request {} notification_id={}",
              outcome.status(),
              outcome.notificationId());
      return outcome;
    } catch (IdempotencyConflictException
        | TemplateNotFoundException
        | IllegalArgumentException e) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", errorCode(e))
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification request rejected");
      throw e;
    } catch (CircuitOpenException open) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CIRCUIT_OPEN")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification store circuit is open");
      throw new NotificationUnavailableException(open);
    } catch (ResilienceException | NotificationStoreException failed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .addKeyValue("duration_ms", millisSince(started))
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
  }

  /**
   * Same effect inside a transaction the caller already opened (event consumers write the inbox
   * event, the notification and the delivery in one commit). No policy is applied here: the caller
   * wraps the whole unit of work.
   */
  public RequestOutcome requestWithinTransaction(
      String scopeKey, RequestNotificationCommand command) {
    return inTransaction(scopeKey, command);
  }

  /** One re-read is enough: the loser of a concurrent insert then sees the winner's rows. */
  private RequestOutcome attempt(String scopeKey, RequestNotificationCommand command) {
    try {
      return unitOfWork.inTransaction(() -> inTransaction(scopeKey, command));
    } catch (StaleNotificationException raced) {
      LOG.atDebug()
          .addKeyValue("operation", OPERATION)
          .log("Concurrent request detected; re-reading");
      return unitOfWork.inTransaction(() -> inTransaction(scopeKey, command));
    }
  }

  private RequestOutcome inTransaction(String scopeKey, RequestNotificationCommand command) {
    String digest = digest(command);
    var known = idempotency.find(scopeKey, OPERATION, command.commandId());
    if (known.isPresent()) {
      if (!known.get().requestDigest().equals(digest)) {
        throw new IdempotencyConflictException();
      }
      return new RequestOutcome(known.get().resourceRef(), false);
    }
    var template =
        inbox
            .findActiveTemplate(command.templateCode(), CHANNEL, LANGUAGE)
            .orElseThrow(TemplateNotFoundException::new);
    template.requireAllowed(command.variables());

    var existing =
        inbox.findByNaturalKey(command.recipientRef(), command.eventRef(), command.templateCode());
    RequestOutcome outcome;
    if (existing.isPresent()) {
      outcome = new RequestOutcome(existing.get().id(), false);
    } else {
      var notification =
          InboxNotification.create(
              UUID.randomUUID(),
              command.recipientRef(),
              command.eventRef(),
              template,
              command.variables(),
              clock.instant());
      inbox.insert(notification);
      if (events != null) {
        events.created(
            notification.id(),
            notification.recipientRef(),
            notification.messageType(),
            notification.rowVersion());
      }
      outcome = new RequestOutcome(notification.id(), true);
    }
    if (!idempotency.register(
        scopeKey, OPERATION, command.commandId(), digest, outcome.notificationId())) {
      throw new StaleNotificationException();
    }
    return outcome;
  }

  /** SHA-256 over a canonical form, so the same request always has the same digest. */
  static String digest(RequestNotificationCommand command) {
    var canonical = new StringBuilder();
    canonical
        .append(command.templateCode())
        .append('|')
        .append(command.recipientRef())
        .append('|')
        .append(command.eventRef());
    for (Map.Entry<String, String> variable : new TreeMap<>(command.variables()).entrySet()) {
      canonical
          .append('|')
          .append(variable.getKey().length())
          .append(':')
          .append(variable.getKey())
          .append('=')
          .append(variable.getValue().length())
          .append(':')
          .append(variable.getValue());
    }
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 is required by the platform", impossible);
    }
  }

  private static String errorCode(RuntimeException e) {
    return switch (e) {
      case IdempotencyConflictException c -> "IDEMPOTENCY_CONFLICT";
      case TemplateNotFoundException t -> "TEMPLATE_NOT_FOUND";
      default -> "INVALID_REQUEST";
    };
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
