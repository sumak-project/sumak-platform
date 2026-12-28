package ec.gob.sumak.media.adapter.out;

import ec.gob.sumak.media.application.port.CommandLog;
import ec.gob.sumak.media.application.port.MediaRepository;
import ec.gob.sumak.media.application.port.MediaStoreException;
import ec.gob.sumak.media.domain.Classification;
import ec.gob.sumak.media.domain.IntentStatus;
import ec.gob.sumak.media.domain.MediaObject;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import ec.gob.sumak.media.domain.UploadIntent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Media objects, upload intents and idempotency records over {@code sumak_media}. */
public final class PostgresMediaStore implements MediaRepository, CommandLog {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresMediaStore.class);
  private static final String MEDIA_COLUMNS =
      "id, owner_ref, resource_kind, object_key, bucket_class, object_version, content_type,"
          + " size_bytes, sha256, status, classification, approved_at, created_at, row_version";
  private static final String INTENT_COLUMNS =
      "id, media_id, requested_by_ref, expected_size, expected_type, expected_sha256, expires_at,"
          + " status, completed_at, row_version";

  private final JdbcTemplate jdbc;

  public PostgresMediaStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(MediaObject media, UploadIntent intent) {
    run(
        "store_insert_media",
        () -> {
          jdbc.update(
              """
              INSERT INTO media_object (id, owner_ref, resource_kind, object_key, bucket_class,
                content_type, size_bytes, sha256, status, classification, created_at, updated_at,
                row_version)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              media.id(),
              media.ownerRef(),
              media.resourceKind().name(),
              media.objectKey(),
              media.bucketClass(),
              media.contentType(),
              media.sizeBytes(),
              media.sha256(),
              media.status().name(),
              media.classification().name(),
              utc(media.createdAt()),
              utc(media.createdAt()),
              media.version());
          return jdbc.update(
              """
              INSERT INTO media_upload_intent (id, media_id, requested_by_ref, expected_size,
                expected_type, expected_sha256, expires_at, status, created_at, updated_at,
                row_version)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              intent.id(),
              intent.mediaId(),
              intent.requestedByRef(),
              intent.expectedSize(),
              intent.expectedType(),
              intent.expectedSha256(),
              utc(intent.expiresAt()),
              intent.status().name(),
              utc(media.createdAt()),
              utc(media.createdAt()),
              intent.version());
        });
  }

  @Override
  public Optional<UploadIntent> findIntent(UUID intentId) {
    return intent("store_find_intent", "", intentId);
  }

  @Override
  public Optional<UploadIntent> lockIntent(UUID intentId) {
    return intent("store_lock_intent", " FOR UPDATE", intentId);
  }

  private Optional<UploadIntent> intent(String operation, String suffix, UUID intentId) {
    return run(
        operation,
        () ->
            jdbc
                .query(
                    "SELECT " + INTENT_COLUMNS + " FROM media_upload_intent WHERE id = ?" + suffix,
                    (rs, row) -> intent(rs),
                    intentId)
                .stream()
                .findFirst());
  }

  @Override
  public Optional<MediaObject> findMedia(UUID mediaId) {
    return run(
        "store_find_media",
        () ->
            jdbc
                .query(
                    "SELECT " + MEDIA_COLUMNS + " FROM media_object WHERE id = ?",
                    (rs, row) -> media(rs),
                    mediaId)
                .stream()
                .findFirst());
  }

  @Override
  public void saveConfirmation(MediaObject media, UploadIntent intent) {
    run(
        "store_save_confirmation",
        () -> {
          jdbc.update(
              """
              UPDATE media_object
              SET status = ?, object_version = ?, approved_at = ?, row_version = ?,
                  updated_at = ?
              WHERE id = ?
              """,
              media.status().name(),
              media.objectVersion(),
              media.approvedAt() == null ? null : utc(media.approvedAt()),
              media.version(),
              utc(intent.completedAt()),
              media.id());
          return jdbc.update(
              """
              UPDATE media_upload_intent
              SET status = ?, completed_at = ?, row_version = ?, updated_at = ?
              WHERE id = ?
              """,
              intent.status().name(),
              utc(intent.completedAt()),
              intent.version(),
              utc(intent.completedAt()),
              intent.id());
        });
  }

  @Override
  public Optional<Entry> find(UUID actorRef, String operation, UUID commandId) {
    return run(
        "store_find_command",
        () ->
            jdbc
                .query(
                    """
                    SELECT request_digest, resource_ref, result_code
                    FROM idempotency_record
                    WHERE scope_key = ? AND operation = ? AND command_id = ?
                    """,
                    (rs, row) ->
                        new Entry(
                            rs.getString("request_digest"),
                            rs.getObject("resource_ref", UUID.class),
                            rs.getString("result_code")),
                    actorRef.toString(),
                    operation,
                    commandId)
                .stream()
                .findFirst());
  }

  @Override
  public boolean record(UUID actorRef, String operation, UUID commandId, Entry entry) {
    return run(
        "store_record_command",
        () ->
            jdbc.update(
                    """
                    INSERT INTO idempotency_record (scope_key, operation, command_id,
                      request_digest, resource_ref, result_code)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT (scope_key, operation, command_id) DO NOTHING
                    """,
                    actorRef.toString(),
                    operation,
                    commandId,
                    entry.requestDigest(),
                    entry.intentRef(),
                    entry.resultCode())
                == 1);
  }

  private static MediaObject media(ResultSet rs) throws SQLException {
    var approved = rs.getObject("approved_at", OffsetDateTime.class);
    return new MediaObject(
        rs.getObject("id", UUID.class),
        rs.getObject("owner_ref", UUID.class),
        ResourceKind.valueOf(rs.getString("resource_kind")),
        rs.getString("object_key"),
        rs.getString("bucket_class"),
        rs.getString("object_version"),
        rs.getString("content_type"),
        rs.getLong("size_bytes"),
        rs.getString("sha256"),
        MediaStatus.valueOf(rs.getString("status")),
        Classification.valueOf(rs.getString("classification")),
        approved == null ? null : approved.toInstant(),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        rs.getLong("row_version"));
  }

  private static UploadIntent intent(ResultSet rs) throws SQLException {
    var completed = rs.getObject("completed_at", OffsetDateTime.class);
    return new UploadIntent(
        rs.getObject("id", UUID.class),
        rs.getObject("media_id", UUID.class),
        rs.getObject("requested_by_ref", UUID.class),
        rs.getLong("expected_size"),
        rs.getString("expected_type"),
        rs.getString("expected_sha256"),
        rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
        IntentStatus.valueOf(rs.getString("status")),
        completed == null ? null : completed.toInstant(),
        rs.getLong("row_version"));
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private static <T> T run(String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("media store failed: {}", failure.getClass().getSimpleName());
      throw new MediaStoreException(failure);
    }
  }
}
