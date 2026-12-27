package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.FundsCommitments;
import ec.gob.sumak.budget.application.port.FundsLines;
import ec.gob.sumak.budget.domain.FundsCommitment;
import ec.gob.sumak.budget.domain.FundsState;
import ec.gob.sumak.budget.domain.LineBalance;
import ec.gob.sumak.budget.domain.RejectionReason;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Line balance and funds decisions in PostgreSQL; both join the transaction of the use case. */
final class PostgresFundsStore implements FundsLines, FundsCommitments {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresFundsStore.class);
  private static final String LOCK_LINE =
      """
      SELECT l.codified_amount, l.committed_amount, v.status = 'PUBLISHED' AS published
      FROM budget_line l
      JOIN budget_version v ON v.id = l.budget_version_id
      WHERE l.id = ?
      FOR UPDATE OF l
      """;
  private static final String COMMIT_LINE =
      """
      UPDATE budget_line
      SET committed_amount = committed_amount + ?, updated_at = now(), row_version = row_version + 1
      WHERE id = ?
      """;
  private static final String SELECT_DECISION =
      """
      SELECT commitment_id, request_ref, line_ref, source_kind, source_ref, amount, state,
             reason_code, version
      FROM funds_commitment
      WHERE request_ref = ?
      """;
  private static final String INSERT_DECISION =
      """
      INSERT INTO funds_commitment (commitment_id, request_ref, line_ref, source_kind, source_ref,
        amount, state, reason_code, version)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT (request_ref) DO NOTHING
      """;

  private final JdbcTemplate jdbc;

  PostgresFundsStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<LineBalance> lockLine(UUID lineRef) {
    return guarded(
        "store_lock_budget_line",
        () ->
            jdbc
                .query(
                    LOCK_LINE,
                    (rs, row) ->
                        new LineBalance(
                            lineRef,
                            rs.getBigDecimal("codified_amount"),
                            rs.getBigDecimal("committed_amount"),
                            rs.getBoolean("published")),
                    lineRef)
                .stream()
                .findFirst());
  }

  @Override
  public void commit(UUID lineRef, BigDecimal amount) {
    int rows = guarded("store_commit_budget_line", () -> jdbc.update(COMMIT_LINE, amount, lineRef));
    if (rows != 1) {
      // The row was locked by this transaction: it cannot vanish, so this is a broken invariant.
      throw new IllegalStateException("locked budget line was not updated");
    }
  }

  @Override
  public Optional<FundsCommitment> findByRequest(UUID requestRef) {
    return guarded(
        "store_find_funds_commitment",
        () ->
            jdbc
                .query(
                    SELECT_DECISION,
                    (rs, row) -> {
                      String reason = rs.getString("reason_code");
                      return new FundsCommitment(
                          rs.getObject("commitment_id", UUID.class),
                          rs.getObject("request_ref", UUID.class),
                          rs.getObject("line_ref", UUID.class),
                          rs.getString("source_kind"),
                          rs.getObject("source_ref", UUID.class),
                          rs.getBigDecimal("amount"),
                          FundsState.valueOf(rs.getString("state")),
                          reason == null ? null : RejectionReason.valueOf(reason),
                          rs.getLong("version"));
                    },
                    requestRef)
                .stream()
                .findFirst());
  }

  @Override
  public boolean insert(FundsCommitment commitment) {
    return guarded(
            "store_insert_funds_commitment",
            () ->
                jdbc.update(
                    INSERT_DECISION,
                    commitment.commitmentRef(),
                    commitment.requestRef(),
                    commitment.lineRef(),
                    commitment.sourceKind(),
                    commitment.sourceRef(),
                    commitment.amount(),
                    commitment.state().name(),
                    commitment.reason() == null ? null : commitment.reason().name(),
                    commitment.version()))
        == 1;
  }

  private static <T> T guarded(String operation, java.util.function.Supplier<T> call) {
    try {
      return call.get();
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("budget store failed: {}", failure.getClass().getSimpleName());
      throw new BudgetStoreException(failure);
    }
  }
}
