package ec.gob.sumak.logging;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.lang.ArchRule;

/** Reusable ArchUnit log guards. Services: {@code @ArchTest static final ArchRule r = ...}. */
public final class LoggingArchRules {
  public static final ArchRule NO_SYSTEM_STREAMS =
      noClasses()
          .should()
          .accessField(System.class, "out")
          .orShould()
          .accessField(System.class, "err")
          .because("use SLF4J; System.out/err bypass structured logging and sanitization");

  public static final ArchRule NO_PRINT_STACK_TRACE =
      noClasses()
          .should()
          .callMethodWhere(JavaCall.Predicates.target(HasName.Predicates.name("printStackTrace")))
          .because("stack traces must go through SLF4J, never to stderr");

  public static final ArchRule NO_JAVA_UTIL_LOGGING =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("java.util.logging..")
          .because("SLF4J is the only logging API");

  private LoggingArchRules() {}
}
