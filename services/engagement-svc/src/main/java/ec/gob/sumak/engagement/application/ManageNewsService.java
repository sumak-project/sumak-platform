package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EventOutbox;
import ec.gob.sumak.engagement.application.port.IdempotencyEntry;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.NewsRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.NewsArticle;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of an existing article: update the content, publish, archive. Every command is
 * idempotent by command id and guarded by the row version the caller last read; the state change,
 * its idempotency record and its outbox event commit in one transaction. Logs carry identifiers
 * only; titles and texts are never logged.
 */
public final class ManageNewsService {
  private static final String SCOPE = "news";
  private static final Logger LOG = LoggerFactory.getLogger(ManageNewsService.class);

  private final NewsRepository news;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final EventOutbox outbox;
  private final Clock clock;

  public ManageNewsService(
      NewsRepository news,
      IdempotencyStore idempotency,
      UnitOfWork unitOfWork,
      EventOutbox outbox,
      Clock clock) {
    this.news = news;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.outbox = outbox;
    this.clock = clock;
  }

  public NewsReceipt update(UpdateNewsCommand c) {
    return run(
        "UpdateNews",
        c.commandId(),
        c.newsId(),
        c.expectedVersion(),
        c.content().toString(),
        (article, now) -> article.revise(c.content(), now),
        NewsChangedEvent.CONTENT_CHANGED);
  }

  public NewsReceipt publish(PublishNewsCommand c) {
    return run(
        "PublishNews",
        c.commandId(),
        c.newsId(),
        c.expectedVersion(),
        "publish:" + c.newsId() + ":" + c.expectedVersion(),
        (article, now) -> article.publish(now),
        NewsChangedEvent.PUBLISHED);
  }

  public NewsReceipt archive(ArchiveNewsCommand c) {
    return run(
        "ArchiveNews",
        c.commandId(),
        c.newsId(),
        c.expectedVersion(),
        "archive:" + c.newsId() + ":" + c.expectedVersion(),
        (article, now) -> article.archive(now),
        NewsChangedEvent.ARCHIVED);
  }

  private NewsReceipt run(
      String operation,
      UUID commandId,
      UUID newsId,
      long expectedVersion,
      String canonical,
      BiFunction<NewsArticle, Instant, NewsArticle> change,
      String eventType) {
    var digest = Digests.of(canonical + "|" + expectedVersion + "|" + newsId);
    var prior = idempotency.find(SCOPE, operation, commandId);
    if (prior.isPresent()) {
      return replay(operation, prior.get(), digest, commandId);
    }
    return unitOfWork.execute(
        () -> apply(operation, commandId, newsId, expectedVersion, digest, change, eventType));
  }

  private NewsReceipt apply(
      String operation,
      UUID commandId,
      UUID newsId,
      long expectedVersion,
      String digest,
      BiFunction<NewsArticle, Instant, NewsArticle> change,
      String eventType) {
    var registered =
        idempotency.register(new IdempotencyEntry(SCOPE, operation, commandId, digest, newsId));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, operation, commandId)
              .orElseThrow(IdempotencyConflictException::new);
      return replay(operation, winner, digest, commandId);
    }
    var article = news.findById(newsId).orElseThrow(NewsNotFoundException::new);
    if (article.rowVersion() != expectedVersion) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("news article {} is at another version than expected", newsId);
      throw new VersionConflictException();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    NewsArticle changed;
    try {
      changed = change.apply(article, now);
    } catch (RuntimeException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", rejected.getClass().getSimpleName())
          .log("command {} rejected for news article {}", commandId, newsId);
      throw rejected;
    }
    if (!news.update(changed, article.rowVersion())) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "VERSION_CONFLICT")
          .log("news article {} changed while the command ran", newsId);
      throw new VersionConflictException();
    }
    outbox.add(
        NewsChangedEvent.of(
            eventType, UUID.randomUUID(), changed.id(), changed.rowVersion(), now));
    LOG.atInfo()
        .addKeyValue("operation", logOperation(operation))
        .log(
            "news article {} moved to version {} by command {}",
            changed.id(),
            changed.rowVersion(),
            commandId);
    return NewsReceipt.of(changed);
  }

  private NewsReceipt replay(
      String operation, IdempotencyEntry entry, String digest, UUID commandId) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", logOperation(operation))
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", commandId);
      throw new IdempotencyConflictException();
    }
    var stored = news.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", logOperation(operation))
        .log("command {} replayed as news article {}", commandId, stored.id());
    return NewsReceipt.of(stored);
  }

  private static String logOperation(String operation) {
    return operation.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
  }
}
