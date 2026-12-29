package ec.gob.sumak.ballot.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * ADR-0008: the urna is not observable by trace. No OpenTelemetry on the classpath, in the code or
 * in the logging configuration, and no trace identifiers anywhere in the module sources.
 */
class UrnaNoObservabilityTest {
  private static final String ROOT = "ec.gob.sumak.ballot";

  private final com.tngtech.archunit.core.domain.JavaClasses production =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
          .importPackages(ROOT);

  @Test
  void productionCodeNeverTouchesOpenTelemetryOrSharedObservabilityLibraries() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "io.opentelemetry..",
            "io.micrometer.tracing..",
            "ec.gob.sumak.observability..",
            "ec.gob.sumak.support..",
            "ec.gob.sumak.messaging..")
        .check(production);
  }

  @Test
  void openTelemetryIsNotOnTheClasspath() {
    assertThatThrownBy(() -> Class.forName("io.opentelemetry.api.OpenTelemetry"))
        .isInstanceOf(ClassNotFoundException.class);
    assertThatThrownBy(() -> Class.forName("io.opentelemetry.api.trace.Span"))
        .isInstanceOf(ClassNotFoundException.class);
    assertThatThrownBy(() -> Class.forName("ec.gob.sumak.observability.SumakObservability"))
        .isInstanceOf(ClassNotFoundException.class);
  }

  @Test
  void loggingConfigurationHasNoOpenTelemetryAppenderAndEnablesUrnaMode() throws IOException {
    var logback = resource("logback.xml");
    assertThat(logback).doesNotContain("opentelemetry").doesNotContain("OpenTelemetry");
    assertThat(logback).contains("<urna>true</urna>");
  }

  @Test
  void sourcesNeverReferenceTraceIdentifiersOrPropagationHeaders() throws IOException {
    var forbidden =
        new String[] {
          "io.opentelemetry", "trace_id", "span_id", "traceparent", "tracestate", "TraceMdc"
        };
    try (Stream<Path> files = Files.walk(Path.of("src/main"))) {
      for (var file : files.filter(Files::isRegularFile).toList()) {
        var text = Files.readString(file, StandardCharsets.UTF_8);
        for (var token : forbidden) {
          assertThat(text).as("%s in %s", token, file).doesNotContain(token);
        }
      }
    }
  }

  private static String resource(String name) throws IOException {
    try (var in = UrnaNoObservabilityTest.class.getClassLoader().getResourceAsStream(name)) {
      assertThat(in).as(name).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
