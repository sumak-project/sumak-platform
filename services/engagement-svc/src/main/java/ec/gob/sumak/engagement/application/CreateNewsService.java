package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.IdempotencyEntry;
import ec.gob.sumak.engagement.application.port.IdempotencyStore;
import ec.gob.sumak.engagement.application.port.NewsRepository;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.domain.NewsArticle;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side: creates an article in DRAFT. Idempotent by command id: the same id and content
 * returns the same article, other content is a conflict. Logs carry identifiers only; titles and
 * texts are never logged.
 */
public final class CreateNewsService {
  static final String OPERATION = "CreateNews";
  private static final String SCOPE = "news";
  private static final Logger LOG = LoggerFactory.getLogger(CreateNewsService.class);

  private final NewsRepository news;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public CreateNewsService(
      NewsRepository news, IdempotencyStore idempotency, UnitOfWork unitOfWork, Clock clock) {
    this.news = news;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public NewsReceipt create(CreateNewsCommand command) {
    var digest = Digests.of(command.content().toString());
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command.commandId());
    }
    return unitOfWork.execute(() -> store(command, digest));
  }

  private NewsReceipt store(CreateNewsCommand command, String digest) {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var article = NewsArticle.draft(UUID.randomUUID(), command.content(), now);
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, command.commandId(), digest, article.id()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.commandId())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command.commandId());
    }
    news.add(article);
    LOG.atInfo()
        .addKeyValue("operation", "create_news")
        .log("news article {} created in DRAFT for command {}", article.id(), command.commandId());
    return NewsReceipt.of(article);
  }

  private NewsReceipt replay(IdempotencyEntry entry, String digest, UUID commandId) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "create_news")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", commandId);
      throw new IdempotencyConflictException();
    }
    var stored = news.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "create_news")
        .log("command {} replayed as news article {}", commandId, stored.id());
    return NewsReceipt.of(stored);
  }
}
