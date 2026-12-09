package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.DestinationStore;
import ec.gob.sumak.notification.application.port.LinkTokenStore;
import ec.gob.sumak.notification.application.port.NotificationStoreException;
import ec.gob.sumak.notification.application.port.StaleNotificationException;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.application.port.UnitOfWork;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * "Connect with Telegram": issues a single-use deep link and completes it when n8n relays the
 * {@code /start <token>} the user sent to the bot, so nobody types or knows the chat id. Only the
 * SHA-256 of the token, phone and chat is stored; the token, chat id and display name are never
 * logged. The welcome goes out through the same signed webhook as every other message; the bot
 * token stays in n8n.
 */
public final class TelegramLinkService {
  private static final Logger LOG = LoggerFactory.getLogger(TelegramLinkService.class);
  private static final String CREATE = "create_telegram_link";
  private static final String STATUS = "get_telegram_link_status";
  private static final String COMPLETE = "complete_telegram_link";
  public static final String WELCOME_TEMPLATE = "TELEGRAM_WELCOME";
  public static final Duration TTL = Duration.ofMinutes(15);

  /** Telegram start payloads allow A-Za-z0-9_- up to 64 characters. */
  public static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{16,64}");

  private static final Pattern BOT = Pattern.compile("[A-Za-z][A-Za-z0-9_]{3,31}");
  private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N} .,'’-]{1,64}");
  private static final Pattern PHONE = Pattern.compile("\\+[1-9][0-9]{7,14}");
  private static final Pattern CHAT = Pattern.compile("-?[0-9]{5,20}");
  private static final int TOKEN_BYTES = 32;
  private static final Duration RETENTION = Duration.ofHours(1);

  public record Link(String deepLink, Instant expiresAt) {}

  /** What a client should offer: nothing, "waiting for the chat" or "Connect with Telegram". */
  public enum Status {
    LINKED,
    PENDING,
    NOT_LINKED
  }

  public enum Result {
    LINKED,
    ALREADY_LINKED,
    INVALID
  }

  private final UnitOfWork unitOfWork;
  private final LinkTokenStore tokens;
  private final DestinationStore destinations;
  private final TelegramDispatcher dispatcher;
  private final Executor sender;
  private final Policy writePolicy;
  private final Clock clock;
  private final String botUsername;
  private final SecureRandom random = new SecureRandom();

  public TelegramLinkService(
      UnitOfWork unitOfWork,
      LinkTokenStore tokens,
      DestinationStore destinations,
      TelegramDispatcher dispatcher,
      Executor sender,
      Policy writePolicy,
      Clock clock,
      String botUsername) {
    this.unitOfWork = unitOfWork;
    this.tokens = tokens;
    this.destinations = destinations;
    this.dispatcher = dispatcher;
    this.sender = sender;
    this.writePolicy = writePolicy;
    this.clock = clock;
    this.botUsername = botUsername == null ? "" : botUsername.strip();
    if (!this.botUsername.isEmpty() && !BOT.matcher(this.botUsername).matches()) {
      throw new IllegalArgumentException("the Telegram bot username is invalid");
    }
  }

  /** True when a bot username is configured, so links can be issued. */
  public boolean enabled() {
    return !botUsername.isEmpty();
  }

  public Link create(UUID recipientRef, String displayName, String phoneE164, UUID commandId) {
    if (recipientRef == null
        || commandId == null
        || displayName == null
        || !NAME.matcher(displayName).matches()
        || (phoneE164 != null && !phoneE164.isEmpty() && !PHONE.matcher(phoneE164).matches())) {
      LOG.atWarn()
          .addKeyValue("operation", CREATE)
          .addKeyValue("error_code", "INVALID_REQUEST")
          .log("Telegram link rejected: invalid input");
      throw new IllegalArgumentException("link request is invalid");
    }
    if (!enabled()) {
      LOG.atWarn()
          .addKeyValue("operation", CREATE)
          .addKeyValue("error_code", "BOT_NOT_CONFIGURED")
          .log("Telegram link unavailable: no bot username configured");
      throw new NotificationUnavailableException(new IllegalStateException("bot not configured"));
    }
    var bytes = new byte[TOKEN_BYTES];
    random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    String phoneHash =
        phoneE164 == null || phoneE164.isEmpty()
            ? null
            : TelegramDestinationService.sha256(phoneE164);
    Instant now = clock.instant();
    Instant expiresAt = now.plus(TTL);
    try {
      writePolicy.execute(
          () ->
              unitOfWork.inTransaction(
                  () -> {
                    tokens.purgeBefore(now.minus(RETENTION));
                    tokens.issue(
                        TelegramDestinationService.sha256(token),
                        recipientRef,
                        displayName,
                        phoneHash,
                        expiresAt);
                    return Boolean.TRUE;
                  }));
    } catch (ResilienceException | NotificationStoreException failed) {
      LOG.atError()
          .addKeyValue("operation", CREATE)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
    LOG.atInfo().addKeyValue("operation", CREATE).log("Telegram link issued");
    return new Link("https://t.me/" + botUsername + "?start=" + token, expiresAt);
  }

  /** LINKED with an active destination, PENDING with an unused unexpired link, else NOT_LINKED. */
  public Status status(UUID recipientRef) {
    if (recipientRef == null) {
      LOG.atWarn()
          .addKeyValue("operation", STATUS)
          .addKeyValue("error_code", "INVALID_REQUEST")
          .log("Telegram link status rejected: invalid input");
      throw new IllegalArgumentException("link status request is invalid");
    }
    Instant now = clock.instant();
    Status status;
    try {
      status =
          writePolicy.execute(
              () ->
                  destinations.hasActive(recipientRef)
                      ? Status.LINKED
                      : tokens.hasPending(recipientRef, now) ? Status.PENDING : Status.NOT_LINKED);
    } catch (ResilienceException | NotificationStoreException failed) {
      LOG.atError()
          .addKeyValue("operation", STATUS)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
    LOG.atInfo().addKeyValue("operation", STATUS).log("Telegram link status {}", status);
    return status;
  }

  /** Completes the link for the chat that sent the token. Never says why a token is invalid. */
  public Result complete(String token, String chatId) {
    if (token == null
        || !TOKEN.matcher(token).matches()
        || chatId == null
        || !CHAT.matcher(chatId).matches()) {
      LOG.atWarn()
          .addKeyValue("operation", COMPLETE)
          .addKeyValue("error_code", "INVALID_REQUEST")
          .log("Telegram link completion rejected: malformed input");
      return Result.INVALID;
    }
    String tokenHash = TelegramDestinationService.sha256(token);
    String chatHash = TelegramDestinationService.sha256(chatId);
    Instant now = clock.instant();
    LinkTokenStore.Claim claim;
    try {
      claim =
          writePolicy.execute(
              () ->
                  unitOfWork.inTransaction(
                      () -> {
                        var found = tokens.claim(tokenHash, chatHash, now);
                        if (found.isPresent() && !found.get().replay()) {
                          var c = found.get();
                          destinations.upsert(
                              NameBasedUuid.of("destination|" + c.recipientRef() + "|TELEGRAM"),
                              c.recipientRef(),
                              c.phoneHash(),
                              chatId);
                        }
                        return found.orElse(null);
                      }));
    } catch (ResilienceException | NotificationStoreException | StaleNotificationException failed) {
      LOG.atError()
          .addKeyValue("operation", COMPLETE)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("Notification store unavailable: {}", failed.getClass().getSimpleName());
      throw new NotificationUnavailableException(failed);
    }
    if (claim == null) {
      LOG.atWarn()
          .addKeyValue("operation", COMPLETE)
          .addKeyValue("error_code", "LINK_INVALID")
          .log("Telegram link completion refused: unknown, used or expired link");
      return Result.INVALID;
    }
    welcome(tokenHash, chatId, claim.displayName());
    LOG.atInfo()
        .addKeyValue("operation", COMPLETE)
        .log("Telegram destination {}", claim.replay() ? "ALREADY_LINKED" : "LINKED");
    return claim.replay() ? Result.ALREADY_LINKED : Result.LINKED;
  }

  /** Sent after the commit; the stable delivery id makes a replay safe because n8n dedupes it. */
  private void welcome(String tokenHash, String chatId, String name) {
    var message =
        new TelegramDispatcher.Message(
            NameBasedUuid.of("welcome|" + tokenHash),
            chatId,
            WELCOME_TEMPLATE,
            Map.of("name", name));
    try {
      sender.execute(
          () -> {
            try {
              var attempt = dispatcher.send(message);
              LOG.atInfo()
                  .addKeyValue("operation", "telegram_welcome")
                  .log("Telegram welcome {}", attempt.outcome());
            } catch (RuntimeException failure) {
              LOG.atError()
                  .addKeyValue("operation", "telegram_welcome")
                  .addKeyValue("error_code", "WELCOME_FAILED")
                  .log("Telegram welcome failed: {}", failure.getClass().getSimpleName());
            }
          });
    } catch (RejectedExecutionException full) {
      LOG.atWarn()
          .addKeyValue("operation", "telegram_welcome")
          .addKeyValue("error_code", "QUEUE_FULL")
          .log("Telegram welcome not queued: sender queue is full");
    }
  }
}
