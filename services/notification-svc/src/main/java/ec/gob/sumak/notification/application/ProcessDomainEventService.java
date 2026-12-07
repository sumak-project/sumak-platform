package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DeliveryStore;
import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.EventInbox;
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
 * destination, a PENDING delivery. The inbox event, the notifications and the delivery rows commit
 * in one transaction, so a redelivered event has no second effect. The Telegram send happens after
 * the commit on {@code dispatchExecutor}: its failure never touches the committed inbox nor the
 * consumer. Logs carry ids and counts only.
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
    List<UUID> toSend =
        policy.execute(() -> unitOfWork.inTransaction(() -> apply(event, plan.get())));
    if (toSend == null) {
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Event already processed event_id={}", event.eventId());
      return Outcome.DUPLICATE;
    }
    for (UUID deliveryId : toSend) {
      dispatchExecutor.execute(() -> telegram.deliver(deliveryId));
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .addKeyValue("duration_ms", millisSince(started))
        .log(
            "Event processed event_id={} template_code={} telegram_deliveries={}",
            event.eventId(),
            plan.get().templateCode(),
            toSend.size());
    return Outcome.PROCESSED;
  }

  /** Returns the deliveries to send after commit, or null when the event was a duplicate. */
  private List<UUID> apply(DomainEvent event, NotificationPlan plan) {
    if (!eventInbox.register(event.eventId(), event.eventType())) {
      return null;
    }
    List<UUID> recipients =
        plan.isBroadcast()
            ? directory.knownRecipients(BROADCAST_LIMIT)
            : List.of(plan.recipientRef());
    var toSend = new ArrayList<UUID>();
    for (UUID recipient : recipients) {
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
    }
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("Applied event_id={} recipients={}", event.eventId(), recipients.size());
    return toSend;
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
