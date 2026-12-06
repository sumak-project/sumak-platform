package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.infrastructure.telemetry.Spans;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;

public final class JdbcIdentityTransaction implements IdentityTransaction {
  private static final Attributes SPAN_ATTRIBUTES =
      Attributes.builder()
          .put("db.system", "postgresql")
          .put("db.operation", "transaction")
          .build();

  private final DataSource dataSource;
  private final OpenTelemetry telemetry;
  private final ThreadLocal<Connection> currentConnection = new ThreadLocal<>();

  public JdbcIdentityTransaction(DataSource dataSource) {
    this(dataSource, OpenTelemetry.noop());
  }

  public JdbcIdentityTransaction(DataSource dataSource, OpenTelemetry telemetry) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  @Override
  public <T> T required(Supplier<T> work) {
    Objects.requireNonNull(work, "work");
    if (currentConnection.get() != null) {
      return work.get();
    }

    // One CLIENT span per database transaction; SQL text and parameters are never recorded.
    return Spans.run(
        telemetry,
        "identity.db.transaction",
        SpanKind.CLIENT,
        SPAN_ATTRIBUTES,
        () -> inTransaction(work));
  }

  private <T> T inTransaction(Supplier<T> work) {
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      currentConnection.set(connection);
      try {
        T result = work.get();
        connection.commit();
        return result;
      } catch (RuntimeException | Error failure) {
        rollback(connection, failure);
        throw failure;
      } finally {
        currentConnection.remove();
      }
    } catch (SQLException failure) {
      throw new IllegalStateException("identity database transaction failed", failure);
    }
  }

  Connection connection() {
    Connection connection = currentConnection.get();
    if (connection == null) {
      throw new IllegalStateException(
          "identity persistence operation requires an active transaction");
    }
    return connection;
  }

  private static void rollback(Connection connection, Throwable originalFailure) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      originalFailure.addSuppressed(rollbackFailure);
    }
  }
}
