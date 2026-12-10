package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.infrastructure.telemetry.OtlpCapture;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** One CLIENT span per database transaction, exported without SQL or exception text. */
class JdbcTracingTest {

  @Test
  void transactionCreatesAnExportedClientSpanAndFeedsTheMdc() throws Exception {
    try (var otlp = new OtlpCapture()) {
      var transaction =
          new JdbcIdentityTransaction(fakeDataSource(), otlp.observability.openTelemetry());
      var traceDuring = new AtomicReference<String>();
      var spanDuring = new AtomicReference<String>();

      var result =
          transaction.required(
              () -> {
                traceDuring.set(MDC.get("trace_id"));
                spanDuring.set(MDC.get("span_id"));
                return "ok";
              });

      assertThat(result).isEqualTo("ok");
      assertThat(traceDuring.get()).matches("[0-9a-f]{32}");
      assertThat(spanDuring.get()).matches("[0-9a-f]{16}");
      assertThat(MDC.get("trace_id")).isNull();
      assertThat(otlp.exported()).contains("identity.db.transaction", "db.system", "postgresql");
    }
  }

  @Test
  void failedTransactionRecordsTheClassNameOnly() throws Exception {
    try (var otlp = new OtlpCapture()) {
      var transaction =
          new JdbcIdentityTransaction(fakeDataSource(), otlp.observability.openTelemetry());

      assertThatThrownBy(
              () ->
                  transaction.required(
                      () -> {
                        throw new IllegalArgumentException("synthetic-cedula-0102030405");
                      }))
          .isInstanceOf(IllegalArgumentException.class);

      assertThat(otlp.exported())
          .contains("error.type", "java.lang.IllegalArgumentException")
          .doesNotContain("synthetic-cedula-0102030405");
    }
  }

  private static DataSource fakeDataSource() {
    Connection connection =
        (Connection)
            Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class},
                (proxy, method, args) ->
                    method.getReturnType() == boolean.class ? Boolean.FALSE : null);
    return (DataSource)
        Proxy.newProxyInstance(
            DataSource.class.getClassLoader(),
            new Class<?>[] {DataSource.class},
            (proxy, method, args) -> "getConnection".equals(method.getName()) ? connection : null);
  }
}
