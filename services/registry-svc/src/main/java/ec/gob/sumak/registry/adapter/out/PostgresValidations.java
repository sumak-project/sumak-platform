package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.registry.application.port.ValidationRepository;
import ec.gob.sumak.registry.domain.EligibilityDecision;
import ec.gob.sumak.registry.domain.Purpose;
import ec.gob.sumak.registry.domain.RegistryValidation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Append-only {@code registry_validation} over {@code sumak_registry}. */
public final class PostgresValidations implements ValidationRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresValidations.class);

  private final JdbcTemplate jdbc;

  public PostgresValidations(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void add(RegistryValidation v) {
    Statements.run(
        LOG,
        "store_add_validation",
        () ->
            jdbc.update(
                """
                INSERT INTO registry_validation (id, registry_id, request_key, purpose, rule_ref,
                  decision, proof_ref, checked_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                v.id(),
                v.registryId().orElse(null),
                v.requestKey(),
                v.purpose().name(),
                v.ruleRef(),
                v.decision().name(),
                v.proofRef().orElse(null),
                Statements.utc(v.checkedAt()),
                v.expiresAt().map(Statements::utc).orElse(null)));
    LOG.atDebug()
        .addKeyValue("operation", "store_add_validation")
        .log("validation {} appended", v.id());
  }

  @Override
  public Optional<RegistryValidation> findById(UUID id) {
    return Statements.run(
        LOG,
        "store_find_validation",
        () ->
            jdbc
                .query(
                    """
                    SELECT id, registry_id, request_key, purpose, rule_ref, decision, proof_ref,
                      checked_at, expires_at
                    FROM registry_validation WHERE id = ?
                    """,
                    (rs, row) -> map(rs),
                    id)
                .stream()
                .findFirst());
  }

  private static RegistryValidation map(ResultSet rs) throws SQLException {
    var expires = rs.getObject("expires_at", OffsetDateTime.class);
    return RegistryValidation.restore(
        rs.getObject("id", UUID.class),
        rs.getObject("registry_id", UUID.class),
        rs.getObject("request_key", UUID.class),
        Purpose.valueOf(rs.getString("purpose")),
        rs.getObject("rule_ref", UUID.class),
        EligibilityDecision.valueOf(rs.getString("decision")),
        rs.getString("proof_ref"),
        rs.getObject("checked_at", OffsetDateTime.class).toInstant(),
        expires == null ? null : expires.toInstant());
  }
}
