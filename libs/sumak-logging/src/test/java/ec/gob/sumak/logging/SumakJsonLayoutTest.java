package ec.gob.sumak.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class SumakJsonLayoutTest {
  private static final Pattern TIMESTAMP = Pattern.compile("\"timestamp\":\"([^\"]+)\"");
  private static final Pattern LEVEL = Pattern.compile("\"level\":\"([A-Z]+)\"");

  private static String firstGroup(Pattern pattern, String line) {
    Matcher matcher = pattern.matcher(line);
    return matcher.find() ? matcher.group(1) : line;
  }

  private static List<String> fieldNames(String json) {
    List<String> names = new ArrayList<>();
    Matcher m = Pattern.compile("\"([a-z_]+)\":\"").matcher(json);
    while (m.find()) {
      names.add(m.group(1));
    }
    return names;
  }

  @Test
  void emitsExactlyTheStandardFieldsInOrder() {
    try (LogCapture capture = new LogCapture("fields", false);
        CorrelationId.Scope scope = CorrelationId.open("corr-12345678")) {
      MDC.put("trace_id", "4bf92f3577b34da6a3ce929d0e0e4736");
      MDC.put("span_id", "00f067aa0ba902b7");
      MDC.put("operation", "link_user");
      MDC.put("duration_ms", "42");
      MDC.put("error_code", "user_not_found");
      capture.logger().warn("rejected {}", "synthetic");
      String line = capture.output();
      assertThat(fieldNames(line))
          .containsExactly(
              "timestamp",
              "level",
              "service",
              "version",
              "environment",
              "message",
              "correlation_id",
              "trace_id",
              "span_id",
              "operation",
              "duration_ms",
              "error_code");
      assertThat(line).contains("\"level\":\"WARN\"", "\"service\":\"test-svc\"");
      assertThat(line).contains("\"version\":\"1.2.3\"", "\"environment\":\"dev\"");
      assertThat(line).contains("\"message\":\"rejected synthetic\"");
      assertThat(line).endsWith("}\n");
      String ts = firstGroup(TIMESTAMP, line);
      assertThat(Instant.parse(ts)).isNotNull();
      assertThat(ts).endsWith("Z");
    } finally {
      MDC.clear();
    }
  }

  @Test
  void optionalFieldsAreOmittedWhenAbsent() {
    try (LogCapture capture = new LogCapture("minimal", false)) {
      capture.logger().info("hello");
      assertThat(fieldNames(capture.output()))
          .containsExactly("timestamp", "level", "service", "version", "environment", "message");
    }
  }

  @Test
  void onlyFourLevelsAreEmitted() {
    try (LogCapture capture = new LogCapture("levels", false)) {
      capture.logger().trace("t");
      capture.logger().debug("d");
      capture.logger().info("i");
      capture.logger().warn("w");
      capture.logger().error("e");
      var levels = capture.output().lines().map(l -> firstGroup(LEVEL, l)).toList();
      assertThat(levels).containsExactly("DEBUG", "DEBUG", "INFO", "WARN", "ERROR");
      assertThat(capture.output()).doesNotContain("FATAL", "TRACE");
    }
  }

  @Test
  void urnaNeverEmitsTraceOrSpanIds() {
    try (LogCapture capture = new LogCapture("urna", true)) {
      MDC.put("trace_id", "4bf92f3577b34da6a3ce929d0e0e4736");
      MDC.put("traceId", "4bf92f3577b34da6a3ce929d0e0e4736");
      MDC.put("span_id", "00f067aa0ba902b7");
      capture.logger().info("urna event");
      assertThat(capture.output()).doesNotContain("trace_id", "span_id", "4bf92f35", "00f067aa");
    } finally {
      MDC.clear();
    }
  }

  @Test
  void acceptsMicrometerMdcKeysAndKeyValuePairs() {
    try (LogCapture capture = new LogCapture("kv", false)) {
      MDC.put("traceId", "4bf92f3577b34da6a3ce929d0e0e4736");
      capture.logger().atInfo().addKeyValue("operation", "sync").log("done");
      assertThat(capture.output())
          .contains("\"trace_id\":\"4bf92f3577b34da6a3ce929d0e0e4736\"", "\"operation\":\"sync\"");
    } finally {
      MDC.clear();
    }
  }

  @Test
  void invalidFieldValuesAndUnknownMdcEntriesAreDropped() {
    try (LogCapture capture = new LogCapture("drop", false)) {
      MDC.put("error_code", "bad code \"with\" spaces");
      MDC.put("duration_ms", "abc");
      MDC.put("user_email", "x@example.org");
      capture.logger().info("m");
      assertThat(capture.output()).doesNotContain("error_code", "duration_ms", "user_email");
    } finally {
      MDC.clear();
    }
  }

  @Test
  void exceptionKeepsTypesButNotMessages() {
    try (LogCapture capture = new LogCapture("ex", false)) {
      capture.logger().error("failed", new IllegalStateException("secret=hunter2 for 0102030405"));
      assertThat(capture.output())
          .contains("IllegalStateException")
          .doesNotContain("hunter2", "0102030405");
    }
  }

  @Test
  void escapesJsonControlCharacters() {
    try (LogCapture capture = new LogCapture("esc", false)) {
      capture.logger().info("line1\nline2 \"quoted\"");
      assertThat(capture.output().lines()).hasSize(1);
      assertThat(capture.output()).contains("line1\\nline2 \\\"quoted\\\"");
    }
  }
}
