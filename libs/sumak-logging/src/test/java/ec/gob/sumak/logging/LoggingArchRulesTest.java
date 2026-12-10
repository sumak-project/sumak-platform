package ec.gob.sumak.logging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

/** Proves the reusable rules actually detect violations (negative tests). */
class LoggingArchRulesTest {
  @SuppressWarnings("unused")
  static class Offender {
    void a() {
      System.out.println("x");
    }

    void b() {
      new RuntimeException().printStackTrace();
    }

    void c() {
      java.util.logging.Logger.getLogger("x");
    }
  }

  private static final com.tngtech.archunit.core.domain.JavaClasses CLASSES =
      new ClassFileImporter().importClasses(Offender.class);

  @Test
  void detectsSystemOut() {
    assertThatThrownBy(() -> LoggingArchRules.NO_SYSTEM_STREAMS.check(CLASSES))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void detectsPrintStackTrace() {
    assertThatThrownBy(() -> LoggingArchRules.NO_PRINT_STACK_TRACE.check(CLASSES))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void detectsJavaUtilLogging() {
    assertThatThrownBy(() -> LoggingArchRules.NO_JAVA_UTIL_LOGGING.check(CLASSES))
        .isInstanceOf(AssertionError.class);
  }
}
