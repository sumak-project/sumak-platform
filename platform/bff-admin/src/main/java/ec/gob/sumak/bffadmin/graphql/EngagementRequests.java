package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.GetNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.LocalizedText;
import ec.gob.sumak.contracts.engagement.v1.NewsBlockContent;
import ec.gob.sumak.contracts.engagement.v1.NewsContent;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateNewsRequest;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Translates GraphQL arguments into engagement-svc requests. Only the shape of values is checked
 * here (UUIDs, versions, page bounds, list bound); texts, icons and the article state belong to
 * engagement-svc.
 */
final class EngagementRequests {
  /** Same bounds as engagement-svc. */
  static final int MAX_PAGE_SIZE = 50;

  static final int MAX_BLOCKS = 60;
  private static final Set<String> STATUSES = Set.of("DRAFT", "PUBLISHED", "ARCHIVED");

  record LocalizedTextInput(String es, String ki) {}

  record BlockInput(String kind, LocalizedTextInput text) {}

  record ContentInput(
      LocalizedTextInput tag,
      String icon,
      LocalizedTextInput title,
      LocalizedTextInput excerpt,
      LocalizedTextInput author,
      List<BlockInput> blocks) {}

  record CreateInput(String commandId, ContentInput content) {}

  record UpdateInput(String commandId, String newsId, int expectedVersion, ContentInput content) {}

  record CommandInput(String commandId, String newsId, int expectedVersion) {}

  private EngagementRequests() {}

  static ListPublishedNewsRequest listPublished(int pageSize, String pageToken) {
    return ListPublishedNewsRequest.newBuilder()
        .setPageSize(pageSize(pageSize))
        .setPageToken(token(pageToken))
        .build();
  }

  static ListNewsRequest list(String status, int pageSize, String pageToken) {
    if (status != null && !STATUSES.contains(status)) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return ListNewsRequest.newBuilder()
        .setStatus(status == null ? "" : status)
        .setPageSize(pageSize(pageSize))
        .setPageToken(token(pageToken))
        .build();
  }

  static GetNewsRequest get(String id) {
    return GetNewsRequest.newBuilder().setNewsId(Wire.uuid(id)).build();
  }

  static CreateNewsRequest create(CreateInput input) {
    return CreateNewsRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setContent(content(input.content()))
        .build();
  }

  static UpdateNewsRequest update(UpdateInput input) {
    return UpdateNewsRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setNewsId(Wire.uuid(input.newsId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .setContent(content(input.content()))
        .build();
  }

  static PublishNewsRequest publish(CommandInput input) {
    return PublishNewsRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setNewsId(Wire.uuid(input.newsId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .build();
  }

  static ArchiveNewsRequest archive(CommandInput input) {
    return ArchiveNewsRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setNewsId(Wire.uuid(input.newsId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .build();
  }

  private static NewsContent content(ContentInput input) {
    if (input == null || input.blocks() == null || input.blocks().size() > MAX_BLOCKS) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var content =
        NewsContent.newBuilder()
            .setTag(text(input.tag()))
            .setIcon(input.icon())
            .setTitle(text(input.title()))
            .setExcerpt(text(input.excerpt()))
            .setAuthor(text(input.author()));
    input.blocks().forEach(block -> content.addBlocks(block(block)));
    return content.build();
  }

  private static NewsBlockContent block(BlockInput input) {
    return NewsBlockContent.newBuilder()
        .setKind(input.kind().toLowerCase(Locale.ROOT))
        .setText(text(input.text()))
        .build();
  }

  private static LocalizedText text(LocalizedTextInput input) {
    var text = LocalizedText.newBuilder().setEs(input.es());
    if (input.ki() != null) {
      text.setKi(input.ki());
    }
    return text.build();
  }

  private static int pageSize(int pageSize) {
    if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return pageSize;
  }

  private static String token(String pageToken) {
    if (pageToken == null) {
      return "";
    }
    // An empty value means "first page" on the wire; refuse it so a cursor is never silently lost.
    if (pageToken.isEmpty() || pageToken.length() > 20) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return pageToken;
  }

  private static long version(int expectedVersion) {
    if (expectedVersion < 1) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return expectedVersion;
  }
}
