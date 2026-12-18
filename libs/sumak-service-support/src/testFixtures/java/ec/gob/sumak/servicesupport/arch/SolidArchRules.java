package ec.gob.sumak.servicesupport.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The statically checkable part of SOLID. Dependency inversion is covered by each service's
 * hexagonal rules; open/closed cannot be checked from bytecode and is left to code review.
 */
public final class SolidArchRules {

  public static final int MAX_PORT_METHODS = 9;
  public static final int MAX_SERVICE_DEPENDENCIES = 9;
  public static final int MAX_SERVICE_PUBLIC_METHODS = 4;

  private static final Logger LOG = LoggerFactory.getLogger(SolidArchRules.class);

  private SolidArchRules() {}

  /** Interface segregation: ports stay small. */
  public static ArchRule portsAreSegregated(String root) {
    LOG.debug("Building interface segregation rule for {}", root);
    return classes()
        .that()
        .resideInAnyPackage(root + ".application.port..", root + ".port..")
        .and()
        .areInterfaces()
        .should(
            atMost(
                MAX_PORT_METHODS,
                "instance methods",
                type ->
                    (int)
                        type.getMethods().stream()
                            .filter(m -> !m.getModifiers().contains(JavaModifier.STATIC))
                            .filter(m -> !m.getModifiers().contains(JavaModifier.SYNTHETIC))
                            .count()));
  }

  /**
   * Single responsibility proxy: a service with too many collaborators or entry points is doing
   * several jobs. Exemptions are recorded debt, listed by simple class name.
   */
  public static ArchRule servicesHaveFewDependencies(String root, Set<String> exempt) {
    return classes()
        .that()
        .resideInAPackage(root + ".application")
        .and()
        .haveSimpleNameEndingWith("Service")
        .should(
            atMost(
                MAX_SERVICE_DEPENDENCIES,
                "constructor dependencies",
                type ->
                    exempt.contains(type.getSimpleName())
                        ? 0
                        : type.getConstructors().stream()
                            .mapToInt(c -> c.getRawParameterTypes().size())
                            .max()
                            .orElse(0)));
  }

  /** Single responsibility proxy: few public entry points per service. */
  public static ArchRule servicesHaveFewPublicMethods(String root) {
    return classes()
        .that()
        .resideInAPackage(root + ".application")
        .and()
        .haveSimpleNameEndingWith("Service")
        .should(
            atMost(
                MAX_SERVICE_PUBLIC_METHODS,
                "public methods",
                type ->
                    (int)
                        type.getMethods().stream()
                            .filter(m -> m.getModifiers().contains(JavaModifier.PUBLIC))
                            .filter(m -> !m.getModifiers().contains(JavaModifier.STATIC))
                            .filter(m -> !m.getModifiers().contains(JavaModifier.SYNTHETIC))
                            .count()));
  }

  /** Liskov substitution proxy: an implementation must not reject part of its own contract. */
  public static ArchRule noUnsupportedOperations(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + "..")
        .should()
        .callConstructorWhere(
            com.tngtech.archunit.base.DescribedPredicate.describe(
                "target UnsupportedOperationException",
                call -> call.getTargetOwner().isEquivalentTo(UnsupportedOperationException.class)));
  }

  private interface Measure {
    int of(JavaClass type);
  }

  private static ArchCondition<JavaClass> atMost(int max, String what, Measure measure) {
    return new ArchCondition<>("have at most " + max + " " + what) {
      @Override
      public void check(JavaClass type, ConditionEvents events) {
        int actual = measure.of(type);
        if (actual > max) {
          events.add(
              SimpleConditionEvent.violated(
                  type, type.getName() + " has " + actual + " " + what + ", limit " + max));
        }
      }
    };
  }
}
