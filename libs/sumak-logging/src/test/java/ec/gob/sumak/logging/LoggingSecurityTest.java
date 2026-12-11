package ec.gob.sumak.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** Security gate: synthetic sensitive samples must never reach the emitted JSON. */
class LoggingSecurityTest {
  private static final List<String> SENSITIVE =
      List.of(
          "eyJhbGciOi" + "JIUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.c2lnbmF0dXJlLXN5bnRoZXRpYw",
          "0102030405",
          "SyntheticPass1",
          "synthetic-secret-value",
          "X-Amz-Signature=deadbeef01",
          "-0.180653",
          "-78.467834",
          "OPTION-A-SYNTHETIC");

  @Test
  void sensitiveSamplesNeverAppearInOutput() {
    try (LogCapture capture = new LogCapture("sec", false)) {
      MDC.put("error_code", "0102030405");
      capture.logger().info("jwt {}", SENSITIVE.get(0));
      capture.logger().info("cedula {}", SENSITIVE.get(1));
      capture
          .logger()
          .info("password" + "=SyntheticPass1 client_" + "secret=synthetic-secret-value");
      capture.logger().info("url https://b.s3.amazonaws.com/k?X-Amz-Signature=deadbeef01");
      capture.logger().info("gps -0.180653, -78.467834");
      capture.logger().info("ballot=OPTION-A-SYNTHETIC");
      capture.logger().error("boom", new RuntimeException("password" + "=SyntheticPass1"));
      String output = capture.output();
      assertThat(output).isNotEmpty();
      SENSITIVE.forEach(s -> assertThat(output).doesNotContain(s));
      assertThat(output).doesNotContain("SyntheticPass1");
    } finally {
      MDC.clear();
    }
  }
}
