package ec.gob.sumak.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class CorrelationIdTest {
  @AfterEach
  void cleanup() {
    MDC.clear();
  }

  @Test
  void generatesWhenAbsent() {
    try (var scope = CorrelationId.open(null)) {
      assertThat(scope.id()).hasSize(36);
      assertThat(CorrelationId.current()).isEqualTo(scope.id());
    }
    assertThat(CorrelationId.current()).isNull();
  }

  @Test
  void reusesWellFormedInboundId() {
    try (var scope = CorrelationId.open("req-abcdef12")) {
      assertThat(MDC.get("correlation_id")).isEqualTo("req-abcdef12");
    }
  }

  @Test
  void replacesMalformedInboundId() {
    try (var scope = CorrelationId.open("bad id\nforged-line")) {
      assertThat(scope.id()).doesNotContain("forged");
    }
  }

  @Test
  void nestedScopeRestoresPreviousValue() {
    try (var outer = CorrelationId.open("outer-12345")) {
      try (var inner = CorrelationId.open("inner-12345")) {
        assertThat(CorrelationId.current()).isEqualTo("inner-12345");
      }
      assertThat(CorrelationId.current()).isEqualTo("outer-12345");
    }
  }

  @Test
  void appearsInLogOutputAndDoesNotLeakAcrossThreads() throws Exception {
    try (LogCapture capture = new LogCapture("corr", false);
        var scope = CorrelationId.open("corr-abcdef01")) {
      capture.logger().info("inside");
      assertThat(capture.output()).contains("\"correlation_id\":\"corr-abcdef01\"");
      AtomicReference<String> other = new AtomicReference<>("unset");
      Thread t = new Thread(() -> other.set(CorrelationId.current()));
      t.start();
      t.join();
      assertThat(other.get()).isNull();
    }
  }
}
