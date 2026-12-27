package ec.gob.sumak.identity.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import ec.gob.sumak.identity.application.port.CitizenProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.architecture.fixtures.resilience.RawOutboundAdapter;
import ec.gob.sumak.identity.architecture.fixtures.resilience.RogueCaller;
import ec.gob.sumak.identity.architecture.fixtures.resilience.UnwrappedConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-355 / ADR-0003: an adapter that calls another system over HTTP is reachable only through
 * its resilience decorator ({@code Resilient*}) and the wiring that builds it, and the wiring never
 * publishes the raw adapter as the port. The rules run on production code and, as negative
 * evidence, on fixtures that violate them.
 */
class ResilienceArchitectureTest {
  private static final String ROOT = "ec.gob.sumak.identity";
  private static final String FIXTURES = ROOT + ".architecture.fixtures.resilience";

  private static JavaClasses production;

  @BeforeAll
  static void importProduction() {
    production =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .importPackages(ROOT);
  }

  private static final DescribedPredicate<JavaClass> OUTBOUND_TRANSPORT =
      DescribedPredicate.describe(
          "use an outbound HTTP client",
          type ->
              type.getDirectDependenciesFromSelf().stream()
                  .anyMatch(d -> d.getTargetClass().getPackageName().startsWith("java.net.http")));

  private static final DescribedPredicate<JavaClass> DECORATOR_OR_WIRING =
      DescribedPredicate.describe(
          "a Resilient* decorator or a *Configuration class",
          type ->
              type.getSimpleName().startsWith("Resilient")
                  || type.getSimpleName().endsWith("Configuration"));

  static ArchRule rawOutboundAdaptersAreReachedOnlyThroughTheirDecorator(String root) {
    return classes()
        .that(OUTBOUND_TRANSPORT)
        .and()
        .resideInAPackage(root + "..")
        .and(DescribedPredicate.not(DECORATOR_OR_WIRING))
        .should()
        .onlyHaveDependentClassesThat(DECORATOR_OR_WIRING);
  }

  static ArchRule wiringPublishesOutboundPortsOnlyThroughTheDecorator(String root) {
    return methods()
        .that()
        .areDeclaredInClassesThat()
        .haveSimpleNameEndingWith("Configuration")
        .and()
        .haveRawReturnType(IdentityProviderSessions.class)
        .should(callAResilientDecorator());
  }

  private static ArchCondition<JavaMethod> callAResilientDecorator() {
    return new ArchCondition<>("build a Resilient* decorator") {
      @Override
      public void check(JavaMethod method, ConditionEvents events) {
        boolean decorated =
            method.getAccessesFromSelf().stream()
                .anyMatch(
                    access -> access.getTargetOwner().getSimpleName().startsWith("Resilient"));
        events.add(
            new SimpleConditionEvent(
                method,
                decorated,
                method.getFullName()
                    + (decorated ? " builds" : " does not build")
                    + " a decorator"));
      }
    };
  }

  @Test
  void productionAdaptersUseTheResilienceDecorator() {
    assertThat(production).isNotEmpty();
    assertThat(production.stream().filter(OUTBOUND_TRANSPORT)).isNotEmpty();
    rawOutboundAdaptersAreReachedOnlyThroughTheirDecorator(ROOT).check(production);
    wiringPublishesOutboundPortsOnlyThroughTheDecorator(ROOT).check(production);
  }

  @Test
  void citizenProviderAndSessionsShareOneDecorator() {
    var decorator =
        production.stream()
            .filter(c -> c.getSimpleName().equals("ResilientKeycloakProvider"))
            .findFirst()
            .orElseThrow();
    assertThat(decorator.isAssignableTo(IdentityProviderSessions.class)).isTrue();
    assertThat(decorator.isAssignableTo(CitizenProvider.class)).isTrue();
  }

  @Test
  void rulesRejectAnUnwrappedAdapter() {
    assertViolation(
        rawOutboundAdaptersAreReachedOnlyThroughTheirDecorator(FIXTURES),
        "RogueCaller",
        RawOutboundAdapter.class,
        RogueCaller.class);
    assertViolation(
        wiringPublishesOutboundPortsOnlyThroughTheDecorator(FIXTURES),
        "UnwrappedConfiguration",
        RawOutboundAdapter.class,
        UnwrappedConfiguration.class);
  }

  private static void assertViolation(ArchRule rule, String evidence, Class<?>... fixtures) {
    var violating = new ClassFileImporter().importClasses(fixtures);
    assertThatThrownBy(() -> rule.check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(evidence);
  }
}
