package ec.gob.sumak.notification.adapter.in.keycloak;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.notification.application.DomainEvent;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import ec.gob.sumak.notification.application.NameBasedUuid;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Polls the Keycloak events and feeds LOGIN, LOGOUT and replaced sessions to the event processor.
 * The event id is a name-based UUID of time, user and type, so the processor's inbox makes every
 * poll idempotent; an in-memory set only spares repeated database round trips. Only events from
 * {@code startup - lookback} on are considered, so a first start does not announce the whole day. A
 * failure of one poll is logged and the next poll tries again. Never logs user ids, tokens or
 * addresses.
 */
final class KeycloakEventPoller implements SmartLifecycle {
  private static final Logger LOG = LoggerFactory.getLogger(KeycloakEventPoller.class);
  private static final String OPERATION = "keycloak_poll";
  private static final int SEEN_LIMIT = 2000;

  private final KeycloakEventSource source;
  private final Consumer<DomainEvent> sink;
  private final Duration interval;
  private final Duration lookback;
  private final Clock clock;
  private final Set<UUID> seen = new LinkedHashSet<>();
  private Instant lowerBound;
  private ScheduledExecutorService executor;
  private volatile boolean running;

  KeycloakEventPoller(
      KeycloakEventSource source,
      Consumer<DomainEvent> sink,
      Duration interval,
      Duration lookback,
      Clock clock) {
    this.source = source;
    this.sink = sink;
    this.interval = interval;
    this.lookback = lookback;
    this.clock = clock;
  }

  /** One poll; package-private so tests drive it without a thread. Returns events delivered. */
  int pollOnce() {
    if (lowerBound == null) {
      lowerBound = clock.instant().minus(lookback);
    }
    try (var correlation = CorrelationId.open(null)) {
      var events = source.fetch(lowerBound);
      var ordered = new java.util.ArrayList<>(events);
      ordered.sort(Comparator.comparingLong(KeycloakEvent::timeMillis));
      int delivered = 0;
      int failed = 0;
      for (KeycloakEvent event : ordered) {
        if (Instant.ofEpochMilli(event.timeMillis()).isBefore(lowerBound)) {
          continue;
        }
        UUID user;
        try {
          user = UUID.fromString(event.userId());
        } catch (IllegalArgumentException notUuid) {
          LOG.atWarn()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", "USER_ID_NOT_UUID")
              .log("Keycloak event skipped: user id is not a UUID");
          continue;
        }
        String type = typeOf(event);
        UUID eventId = NameBasedUuid.of("keycloak|" + event.timeMillis() + "|" + user + "|" + type);
        if (seen.contains(eventId)) {
          continue;
        }
        try {
          sink.accept(
              new DomainEvent(
                  eventId,
                  type,
                  Instant.ofEpochMilli(event.timeMillis()),
                  user,
                  java.util.Map.of()));
          remember(eventId);
          delivered++;
        } catch (RuntimeException failure) {
          failed++;
          LOG.atError()
              .addKeyValue("operation", OPERATION)
              .addKeyValue("error_code", "EVENT_FAILED")
              .log("Keycloak event not processed: {}", failure.getClass().getSimpleName());
        }
      }
      LOG.atDebug()
          .addKeyValue("operation", OPERATION)
          .log("Poll finished fetched={} delivered={} failed={}", events.size(), delivered, failed);
      return delivered;
    } catch (IOException failure) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "KEYCLOAK_UNAVAILABLE")
          .log("Keycloak events not read: {}", failure.getClass().getSimpleName());
      return 0;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return 0;
    }
  }

  /** A session ended by a newer sign-in is not a logout: it must not revoke push devices. */
  private static String typeOf(KeycloakEvent event) {
    if ("LOGIN".equals(event.type())) {
      return EventNotificationMapper.LOGIN;
    }
    return event.sessionReplaced()
        ? EventNotificationMapper.SESSION_REPLACED
        : EventNotificationMapper.LOGOUT;
  }

  private void remember(UUID eventId) {
    seen.add(eventId);
    if (seen.size() > SEEN_LIMIT) {
      var iterator = seen.iterator();
      iterator.next();
      iterator.remove();
    }
  }

  @Override
  public void start() {
    running = true;
    executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("keycloak-poller").daemon().factory());
    executor.scheduleWithFixedDelay(
        () -> {
          try {
            pollOnce();
          } catch (RuntimeException failure) {
            // A thrown task would cancel the schedule.
            LOG.atError()
                .addKeyValue("operation", OPERATION)
                .addKeyValue("error_code", "POLL_FAILED")
                .log("Keycloak poll failed: {}", failure.getClass().getSimpleName());
          }
        },
        interval.toMillis(),
        interval.toMillis(),
        TimeUnit.MILLISECONDS);
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("Keycloak poller started interval_ms={}", interval.toMillis());
  }

  @Override
  public void stop() {
    running = false;
    if (executor != null) {
      executor.shutdownNow();
    }
    LOG.atInfo().addKeyValue("operation", OPERATION).log("Keycloak poller stopped");
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  /** Adapter between the poller and the application service. */
  static Consumer<DomainEvent> sink(ProcessDomainEventService service) {
    return service::process;
  }
}
