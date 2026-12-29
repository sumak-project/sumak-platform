package ec.gob.sumak.works.adapter.out;

import ec.gob.sumak.works.application.port.PaymentVouchers;
import ec.gob.sumak.works.application.port.WorkStoreException;
import ec.gob.sumak.works.domain.PaymentVoucher;
import ec.gob.sumak.works.domain.VoucherState;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Payment vouchers in PostgreSQL; every statement joins the transaction of the use case. */
final class PostgresPaymentVouchers implements PaymentVouchers {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresPaymentVouchers.class);
  private static final String SELECT =
      """
      SELECT certificate_ref, work_id, line_ref, request_ref, claimed_amount, state,
             commitment_ref, reason_code, row_version
      FROM payment_voucher
      WHERE request_ref = ?
      """;
  private static final String INSERT =
      """
      INSERT INTO payment_voucher (certificate_ref, work_id, line_ref, request_ref,
        claimed_amount, state, registered_by)
      VALUES (?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT DO NOTHING
      """;
  private static final String UPDATE =
      """
      UPDATE payment_voucher
      SET state = ?, commitment_ref = ?, reason_code = ?, row_version = ?, updated_at = now()
      WHERE request_ref = ? AND row_version = ?
      """;

  private final JdbcTemplate jdbc;

  PostgresPaymentVouchers(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<PaymentVoucher> findByRequest(UUID requestRef) {
    return select("store_find_voucher", SELECT, requestRef);
  }

  @Override
  public Optional<PaymentVoucher> lockByRequest(UUID requestRef) {
    return select("store_lock_voucher", SELECT + " FOR UPDATE", requestRef);
  }

  @Override
  public boolean insert(PaymentVoucher voucher, UUID actorRef) {
    return guarded(
        "store_insert_voucher",
        () ->
            jdbc.update(
                    INSERT,
                    voucher.certificateRef(),
                    voucher.workRef(),
                    voucher.lineRef(),
                    voucher.requestRef(),
                    voucher.claimedAmount(),
                    voucher.state().name(),
                    actorRef)
                == 1);
  }

  @Override
  public void save(PaymentVoucher voucher) {
    int rows =
        guarded(
            "store_save_voucher",
            () ->
                jdbc.update(
                    UPDATE,
                    voucher.state().name(),
                    voucher.commitmentRef(),
                    voucher.reasonCode(),
                    voucher.version(),
                    voucher.requestRef(),
                    voucher.version() - 1));
    if (rows != 1) {
      // The row is locked by the use case, so this is unreachable unless the version was skipped.
      throw new IllegalStateException("voucher changed concurrently");
    }
  }

  private Optional<PaymentVoucher> select(String operation, String sql, UUID requestRef) {
    return guarded(
        operation,
        () ->
            jdbc
                .query(
                    sql,
                    (rs, row) ->
                        new PaymentVoucher(
                            rs.getObject("certificate_ref", UUID.class),
                            rs.getObject("work_id", UUID.class),
                            rs.getObject("line_ref", UUID.class),
                            rs.getObject("request_ref", UUID.class),
                            rs.getBigDecimal("claimed_amount"),
                            VoucherState.valueOf(rs.getString("state")),
                            rs.getObject("commitment_ref", UUID.class),
                            rs.getString("reason_code"),
                            rs.getLong("row_version")),
                    requestRef)
                .stream()
                .findFirst());
  }

  private static <T> T guarded(String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      LOG.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("voucher store failed: {}", failure.getClass().getSimpleName());
      throw new WorkStoreException(failure);
    }
  }
}
