package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.registry.application.port.BatchRepository;
import ec.gob.sumak.registry.application.port.RegistryStoreException;
import ec.gob.sumak.registry.domain.BatchStatus;
import ec.gob.sumak.registry.domain.RegistryImportBatch;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code registry_import_batch} over {@code sumak_registry}, lease columns included. */
public final class PostgresBatchRepository implements BatchRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresBatchRepository.class);
  private static final String COLUMNS =
      """
      id, source_system, external_key, object_ref, digest, effective_date, row_count,
      accepted_count, rejected_count, status, created_at, updated_at, row_version,
      claimed_by, lease_until, attempts, reject_reason
      """;

  private final JdbcTemplate jdbc;

  public PostgresBatchRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<RegistryImportBatch> findById(UUID id) {
    return Statements.run(
        LOG,
        "store_find_batch",
        () ->
            jdbc
                .query(
                    "SELECT " + COLUMNS + " FROM registry_import_batch WHERE id = ?",
                    (rs, row) -> map(rs),
                    id)
                .stream()
                .findFirst());
  }

  @Override
  public Optional<RegistryImportBatch> findBySourceAndKey(String sourceSystem, String externalKey) {
    return Statements.run(
        LOG,
        "store_find_batch_by_key",
        () ->
            jdbc
                .query(
                    "SELECT "
                        + COLUMNS
                        + " FROM registry_import_batch WHERE source_system = ? AND external_key = ?",
                    (rs, row) -> map(rs),
                    sourceSystem,
                    externalKey)
                .stream()
                .findFirst());
  }

  @Override
  public void add(RegistryImportBatch b) {
    Statements.run(
        LOG,
        "store_add_batch",
        () ->
            jdbc.update(
                "INSERT INTO registry_import_batch ("
                    + COLUMNS
                    + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                b.id(),
                b.sourceSystem(),
                b.externalKey(),
                b.objectRef(),
                b.digest(),
                b.effectiveDate(),
                b.rowCount(),
                b.acceptedCount(),
                b.rejectedCount(),
                b.status().name(),
                Statements.utc(b.createdAt()),
                Statements.utc(b.updatedAt()),
                b.rowVersion(),
                b.claimedBy().orElse(null),
                b.leaseUntil().map(Statements::utc).orElse(null),
                b.attempts(),
                b.rejectReason().orElse(null)));
    LOG.atDebug().addKeyValue("operation", "store_add_batch").log("batch {} added", b.id());
  }

  @Override
  public void update(RegistryImportBatch b) {
    int updated =
        Statements.run(
            LOG,
            "store_update_batch",
            () ->
                jdbc.update(
                    """
                    UPDATE registry_import_batch SET row_count = ?, accepted_count = ?,
                      rejected_count = ?, status = ?, updated_at = ?, row_version = ?,
                      claimed_by = ?, lease_until = ?, attempts = ?, reject_reason = ?
                    WHERE id = ? AND row_version = ?
                    """,
                    b.rowCount(),
                    b.acceptedCount(),
                    b.rejectedCount(),
                    b.status().name(),
                    Statements.utc(b.updatedAt()),
                    b.rowVersion(),
                    b.claimedBy().orElse(null),
                    b.leaseUntil().map(Statements::utc).orElse(null),
                    b.attempts(),
                    b.rejectReason().orElse(null),
                    b.id(),
                    b.rowVersion() - 1));
    if (updated != 1) {
      LOG.atWarn()
          .addKeyValue("operation", "store_update_batch")
          .addKeyValue("error_code", "BATCH_VERSION_CONFLICT")
          .log("batch {} not updated: stored version differs", b.id());
      throw new RegistryStoreException(new IllegalStateException("batch version conflict"));
    }
  }

  private static RegistryImportBatch map(ResultSet rs) throws SQLException {
    var lease = rs.getObject("lease_until", OffsetDateTime.class);
    return RegistryImportBatch.restore(
        rs.getObject("id", UUID.class),
        rs.getString("source_system"),
        rs.getString("external_key"),
        rs.getObject("object_ref", UUID.class),
        rs.getString("digest"),
        rs.getObject("effective_date", java.time.LocalDate.class),
        rs.getInt("row_count"),
        rs.getInt("accepted_count"),
        rs.getInt("rejected_count"),
        BatchStatus.valueOf(rs.getString("status")),
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
        rs.getLong("row_version"),
        rs.getString("claimed_by"),
        lease == null ? null : lease.toInstant(),
        rs.getInt("attempts"),
        rs.getString("reject_reason"));
  }
}
