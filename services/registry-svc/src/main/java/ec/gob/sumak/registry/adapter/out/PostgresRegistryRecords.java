package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.registry.application.port.RegistryRecordRepository;
import ec.gob.sumak.registry.domain.RecordStatus;
import ec.gob.sumak.registry.domain.RegistryRecord;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code registry_record} over {@code sumak_registry}. Documents are looked up by HMAC only. */
public final class PostgresRegistryRecords implements RegistryRecordRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresRegistryRecords.class);
  private static final String COLUMNS =
      "r.id, r.batch_id, r.document_hmac, r.document_cipher, r.name_cipher, r.birth_date,"
          + " r.parish_ref, r.status, r.valid_from, r.valid_until, r.created_at, r.updated_at,"
          + " r.row_version";

  private final JdbcTemplate jdbc;

  public PostgresRegistryRecords(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void addAll(Collection<RegistryRecord> records) {
    Statements.run(
        LOG,
        "store_add_records",
        () -> {
          for (var r : records) {
            jdbc.update(
                """
                INSERT INTO registry_record (id, batch_id, document_hmac, document_cipher,
                  name_cipher, birth_date, parish_ref, status, valid_from, valid_until, created_at,
                  updated_at, row_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                r.id(),
                r.batchId(),
                r.documentHmac(),
                r.documentCipher(),
                r.nameCipher(),
                r.birthDate(),
                r.parishRef(),
                r.status().name(),
                r.validFrom(),
                r.validUntil().orElse(null),
                Statements.utc(r.createdAt()),
                Statements.utc(r.updatedAt()),
                r.rowVersion());
          }
          return null;
        });
    LOG.atDebug()
        .addKeyValue("operation", "store_add_records")
        .log("{} registry records appended", records.size());
  }

  @Override
  public Optional<RegistryRecord> findByBatchAndDocumentHmac(UUID batchId, String documentHmac) {
    return Statements.run(
        LOG,
        "store_find_record_in_batch",
        () ->
            jdbc
                .query(
                    "SELECT "
                        + COLUMNS
                        + " FROM registry_record r WHERE r.batch_id = ? AND r.document_hmac = ?",
                    (rs, row) -> map(rs),
                    batchId,
                    documentHmac)
                .stream()
                .findFirst());
  }

  @Override
  public Optional<RegistryRecord> findLatestByDocumentHmac(String documentHmac) {
    return Statements.run(
        LOG,
        "store_find_latest_record",
        () ->
            jdbc
                .query(
                    "SELECT "
                        + COLUMNS
                        + " FROM registry_record r JOIN registry_import_batch b ON b.id = r.batch_id"
                        + " WHERE r.document_hmac = ? AND b.status = 'ACTIVE'"
                        + " ORDER BY b.effective_date DESC, b.created_at DESC LIMIT 1",
                    (rs, row) -> map(rs),
                    documentHmac)
                .stream()
                .findFirst());
  }

  @Override
  public long countByBatch(UUID batchId) {
    return Statements.run(
        LOG,
        "store_count_records",
        () ->
            jdbc.queryForObject(
                "SELECT count(*) FROM registry_record WHERE batch_id = ?", Long.class, batchId));
  }

  private static RegistryRecord map(ResultSet rs) throws SQLException {
    var until = rs.getObject("valid_until", LocalDate.class);
    return RegistryRecord.restore(
        rs.getObject("id", UUID.class),
        rs.getObject("batch_id", UUID.class),
        rs.getString("document_hmac"),
        rs.getBytes("document_cipher"),
        rs.getBytes("name_cipher"),
        rs.getObject("birth_date", LocalDate.class),
        rs.getObject("parish_ref", UUID.class),
        RecordStatus.valueOf(rs.getString("status")),
        rs.getObject("valid_from", LocalDate.class),
        until,
        rs.getObject("created_at", OffsetDateTime.class).toInstant(),
        rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
        rs.getLong("row_version"));
  }
}
