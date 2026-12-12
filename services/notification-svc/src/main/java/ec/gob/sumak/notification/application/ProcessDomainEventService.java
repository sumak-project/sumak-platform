package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeliveryCanceller;
import ec.gob.sumak.notification.application.port.DeliveryDispatcher;
import ec.gob.sumak.notification.application.port.DeliveryStore;
import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.DeviceStore;
import ec.gob.sumak.notification.application.port.EventInbox;
import ec.gob.sumak.notification.application.port.FcmDeliveryStore;
import ec.gob.sumak.notification.application.port.RecipientDirectory;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.resilience.Policy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns one domain event into an IN_APP notification and, for recipients with an active Telegram
 * destination, a PENDING delivery, plus one PENDING FCM delivery per active device of the
 * recipient. A logout event first revokes every device of the user, so the logout itself and later
 * events are not pushed. An account suspension first cancels the recipient's unsent (PENDING)
 * external deliveries and keeps the in-app rows. An event id seen again with another payload digest
 * is rejected without effect ({@link EventDigestMismatchException}). The inbox event, the
 * notifications, the revocation and the delivery rows commit in one transaction, so a redelivered
 * event has no second effect. The sends happen after the commit on their own executors: a failure
 * never touches the committed inbox nor the consumer. Logs carry ids and counts only.
 */
public final class ProcessDomainEventService {
  private static final Logger LOG = LoggerFactory.getLogger(ProcessDomainEventService.class);
  private static final String OPERATION = "process_domain_event";
  static final String SCOPE = "event-consumer";

  /** Cap of a broadcast: the first recipients in a stable order. */
  public static final int BROADCAST_LIMIT = 500;

  /** What happened to the event. */
  public enum Outcome {
    PROCESSED,
    DUPLICATE,
    IGNORED
  }

  private final UnitOfWork unitOfWork;
  private final EventNotificationMapper mapper;
  private final RequestNotificationService requests;
  private final EventInbox eventInbox;
  private final DestinationStore destinations;
  private final DeliveryStore deliveries;
  private final RecipientDirectory directory;
  private final TelegramDeliveryService telegram;
  private final Policy policy;
  private final Executor dispatchExecutor;
  private final boolean telegramEnabled;
  private final FcmChannel fcm;
  private final DeliveryDispatcher dispatcher;
  private final DeliveryCanceller canceller;

  /** The FCM collaborators; absent when no FCM credential is configured. */
  public record FcmChannel(
      DeviceStore devices,
      FcmDeliveryStore deliveries,
      FcmDeliveryService delivery,
      Executor executor) {}

  /** Events already applied: ids to send once the transaction committed. */
  private record Pending(List<UUID> telegram, List<UUID> fcm) {}

  public ProcessDomainEventService(
      UnitOfWork unitOfWork,
      EventNotificationMapper mapper,
      RequestNotificationService requests,
      EventInbox eventInbox,
      DestinationStore destinations,
      DeliveryStore deliveries,
      RecipientDirectory directory,
      TelegramDeliveryService telegram,
      Policy policy,
      Executor dispatchExecutor,
      boolean telegramEnabled) {
    this(
        unitOfWork,
        mapper,
        requests,
        eventInbox,
        destinations,
        deliveries,
        directory,
        telegram,
        policy,
        dispatchExecutor,
        telegramEnabled,
        null);
  }

  public ProcessDomainEventService(
      UnitOfWork unitOfWork,
      EventNotificationMapper mapper,
      RequestNotificationService requests,
      EventInbox eventInbox,
      DestinationStore destinations,
      DeliveryStore deliveries,
      RecipientDirectory directory,
      TelegramDeliveryService telegram,
      Policy policy,
      Executor dispatchExecutor,
      boolean telegramEnabled,
      FcmChannel fcm) {
    this(
        unitOfWork,
        mapper,
        requests,
        eventInbox,
        destinations,
        deliveries,
        directory,
        telegram,
        policy,
        dispatchExecutor,
        telegramEnabled,
        fcm,
        null);
  }

  /** With a dispatcher the committed deliveries go to the work queue instead of the executors. */
  public ProcessDomainEventService(
      UnitOfWork unitOfWork,
      EventNotificationMapper mapper,
      RequestNotificationService requests,
      EventInbox eventInbox,
      DestinationStore destinations,
      DeliveryStore deliveries,
      RecipientDirectory directory,
      TelegramDeliveryService telegram,
      Policy policy,
      Executor dispatchExecutor,
      boolean telegramEnabled,
      FcmChannel fcm,
      DeliveryDispatcher dispatcher) {
    this(
        unitOfWork,
        mapper,
        requests,
        eventInbox,
        destinations,
        deliveries,
        directory,
        telegram,
        policy,
        dispatchExecutor,
        telegramEnabled,
        fcm,
        dispatcher,
        null);
  }

  /** With a canceller, AccountSuspended also cancels the unsent external deliveries. */
  public ProcessDomainEventService(
      UnitOfWork unitOfWork,
      EventNotificationMapper mapper,
      RequestNotificationService requests,
      EventInbox eventInbox,
      DestinationStore destinations,
      DeliveryStore deliveries,
      RecipientDirectory directory,
      TelegramDeliveryService telegram,
      Policy policy,
      Executor dispatchExecutor,
      boolean telegramEnabled,
      FcmChannel fcm,
      DeliveryDispatcher dispatcher,
      DeliveryCanceller canceller) {
    this.canceller = canceller;
    this.dispatcher = dispatcher;
    this.unitOfWork = unitOfWork;
    this.mapper = mapper;
    this.requests = requests;
    this.eventInbox = eventInbox;
    this.destinations = destinations;
    this.deliveries = deliveries;
    this.directory = directory;
    this.telegram = telegram;
    this.policy = policy;
    this.dispatchExecutor = dispatchExecutor;
    this.telegramEnabled = telegramEnabled;
    this.fcm = fcm;
  }

  public Outcome process(DomainEvent event) {
    long started = System.nanoTime();
    var plan = mapper.map(event);
    if (plan.isEmpty()) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_TYPE_UNKNOWN")
          .log("No notification mapping for event_type={}; skipped", event.eventType());
      return Outcome.IGNORED;
    }
    Pending toSend = policy.execute(() -> unitOfWork.inTransaction(() -> apply(event, plan.get())));
    if (toSend == null) {
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Event already processed event_id={}", event.eventId());
      return Outcome.DUPLICATE;
    }
    for (UUID deliveryId : toSend.telegram()) {
      if (!enqueue(DeliveryDispatcher.Channel.TELEGRAM, deliveryId)) {
        dispatchExecutor.execute(() -> telegram.deliver(deliveryId));
      }
    }
    for (UUID deliveryId : toSend.fcm()) {
      if (!enqueue(DeliveryDispatcher.Channel.FCM, deliveryId)) {
        fcm.executor().execute(() -> fcm.delivery().deliver(deliveryId));
      }
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .addKeyValue("duration_ms", millisSince(started))
        .log(
            "Event processed event_id={} template_code={} telegram_deliveries={}"
                + " fcm_deliveries={}",
            event.eventId(),
            plan.get().templateCode(),
            toSend.telegram().size(),
            toSend.fcm().size());
    return Outcome.PROCESSED;
  }

  /**
   * Publishes the task when a work queue is configured. Returns true when the queue owns the
   * delivery; on a broker failure the row stays PENDING for the sweeper and nothing is sent inline.
   */
  private boolean enqueue(DeliveryDispatcher.Channel channel, UUID deliveryId) {
    if (dispatcher == null) {
      return false;
    }
    try {
      dispatcher.publish(channel, deliveryId);
    } catch (RuntimeException failure) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "QUEUE_PUBLISH_FAILED")
          .log(
              "Work queue unavailable for {} delivery_id={}; the sweeper will pick it up: {}",
              channel,
              deliveryId,
              failure.getClass().getSimpleName());
    }
    return true;
  }

  /** Returns the deliveries to send after commit, or null when the event was a duplicate. */
  private Pending apply(DomainEvent event, NotificationPlan plan) {
    switch (eventInbox.register(event.eventId(), event.eventType(), event.digest())) {
      case DUPLICATE -> {
        return null;
      }
      case DIGEST_MISMATCH -> {
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "EVENT_DIGEST_MISMATCH")
            .log(
                "Event id reused with a different payload digest event_id={}; no effect applied",
                event.eventId());
        throw new EventDigestMismatchException();
      }
      case RECORDED -> {}
    }
    List<UUID> recipients =
        plan.isBroadcast()
            ? directory.knownRecipients(BROADCAST_LIMIT)
            : List.of(plan.recipientRef());
    var toSend = new ArrayList<UUID>();
    var toPush = new ArrayList<UUID>();
    for (UUID recipient : recipients) {
      if (canceller != null
          && EventNotificationMapper.ACCOUNT_SUSPENDED.equals(event.eventType())) {
        // Before this event's own deliveries are created: only earlier, unsent ones are cancelled.
        int cancelled = canceller.cancelPending(recipient);
        LOG.atInfo()
            .addKeyValue("operation", OPERATION)
            .log(
                "Suspension cancelled pending external deliveries event_id={} count={}",
                event.eventId(),
                cancelled);
      }
      if (fcm != null && EventNotificationMapper.LOGOUT.equals(event.eventType())) {
        int revoked = fcm.devices().revokeAll(recipient);
        LOG.atInfo()
            .addKeyValue("operation", OPERATION)
            .log("Logout revoked FCM devices event_id={} count={}", event.eventId(), revoked);
      }
      requests.requestWithinTransaction(
          SCOPE,
          new RequestNotificationCommand(
              plan.templateCode(),
              recipient,
              event.eventId(),
              NameBasedUuid.of(
                  "in-app|" + event.eventId() + "|" + recipient + "|" + plan.templateCode()),
              plan.variables()));
      if (telegramEnabled && destinations.hasActive(recipient)) {
        var delivery =
            new DeliveryStore.Delivery(
                NameBasedUuid.of(
                    "telegram|" + event.eventId() + "|" + recipient + "|" + plan.templateCode()),
                event.eventId(),
                recipient,
                plan.templateCode(),
                plan.variables(),
                0);
        if (deliveries.insertPending(delivery)) {
          toSend.add(delivery.id());
        }
      }
      if (fcm != null) {
        for (UUID device : fcm.devices().activeDeviceIds(recipient)) {
          var push =
              new FcmDeliveryStore.Delivery(
                  NameBasedUuid.of(
                      "fcm|" + event.eventId() + "|" + device + "|" + plan.templateCode()),
                  event.eventId(),
                  recipient,
                  device,
                  plan.templateCode(),
                  plan.variables(),
                  0);
          if (fcm.deliveries().insertPending(push)) {
            toPush.add(push.id());
          }
        }
      }
    }
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("Applied event_id={} recipients={}", event.eventId(), recipients.size());
    return new Pending(toSend, toPush);
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
