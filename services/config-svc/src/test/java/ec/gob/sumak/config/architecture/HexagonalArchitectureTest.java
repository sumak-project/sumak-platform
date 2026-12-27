package ec.gob.sumak.config.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.config.architecture.fixtures.adapter.in.LeakyInboundAdapter;
import ec.gob.sumak.config.architecture.fixtures.adapter.out.LeakyController;
import ec.gob.sumak.config.architecture.fixtures.adapter.out.LeakyOutboundAdapter;
import ec.gob.sumak.config.architecture.fixtures.adapter.out.LeakyRestController;
import ec.gob.sumak.config.architecture.fixtures.application.LeakyApplication;
import ec.gob.sumak.config.architecture.fixtures.bootstrap.LeakyBootstrap;
import ec.gob.sumak.config.architecture.fixtures.domain.LeakyDomain;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Hexagonal boundaries for config-svc. Every rule takes the root package it applies to, so the same
 * rule checks the production code and, as negative evidence, the violating classes in the {@code
 * fixtures} test package. No rule may pass on an empty selection.
 *
 * <p>No JPA fixture exists: no JPA library is on the classpath.
 */
class HexagonalArchitectureTest {

  private static final String ROOT = "ec.gob.sumak.config";
  private static final String FIXTURES = ROOT + ".architecture.fixtures";

  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
            .importPackages(ROOT);
  }

  // Rules

  static ArchRule domainDependsOnNoOuterLayer(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + ".domain..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(root + ".application..", root + ".port..", root + ".adapter..");
  }

  static ArchRule applicationAndPortsDoNotDependOnAdapters(String root) {
    return noClasses()
        .that()
        .resideInAnyPackage(root + ".application..", root + ".port..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage(root + ".adapter..");
  }

  static ArchRule coreHasNoFrameworkDependencies(String root) {
    return noClasses()
        .that()
        .resideInAnyPackage(root + ".domain..", root + ".application..", root + ".port..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework..",
            "com.fasterxml.jackson..",
            "tools.jackson..",
            "io.micrometer..");
  }

  /** The domain stays dependency-free; application and ports may log through SLF4J only. */
  static ArchRule domainHasNoLogging(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + ".domain..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("org.slf4j..", "ch.qos.logback..", "ec.gob.sumak.logging..");
  }

  /** Only adapters may use the shared logging library; core code uses the SLF4J API. */
  static ArchRule coreDoesNotUseSharedLoggingLibrary(String root) {
    return noClasses()
        .that()
        .resideInAnyPackage(root + ".application..", root + ".port..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("ch.qos.logback..", "ec.gob.sumak.logging..");
  }

  static ArchRule persistenceTypesStayInsideAdapters(String root) {
    return noClasses()
        .that()
        .resideOutsideOfPackage(root + ".adapter..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "java.sql..",
            "javax.sql..",
            "jakarta.persistence..",
            "org.hibernate..",
            "org.springframework.jdbc..",
            "org.flywaydb..",
            "org.postgresql..");
  }

  static ArchRule transportTypesStayInsideAdapters(String root) {
    return noClasses()
        .that()
        .resideOutsideOfPackage(root + ".adapter..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "io.grpc..",
            "com.google.protobuf..",
            "com.google.rpc..",
            "ec.gob.sumak.contracts..",
            "org.apache.kafka..",
            "io.netty..",
            "java.net.http..");
  }

  static ArchRule inboundAdaptersDoNotDependOnOutboundAdapters(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + ".adapter.in..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage(root + ".adapter.out..");
  }

  /** Any other service package is foreign; only the generated contract types are shared. */
  static ArchRule noForeignSumakImports(String root) {
    return noClasses()
        .should()
        .dependOnClassesThat(
            resideInAPackage("ec.gob.sumak..")
                .and(
                    resideOutsideOfPackages(
                        root + "..",
                        "ec.gob.sumak.contracts..",
                        "ec.gob.sumak.logging..",
                        "ec.gob.sumak.messaging..",
                        "ec.gob.sumak.support..",
                        "ec.gob.sumak.observability..",
                        "ec.gob.sumak.resilience..")));
  }

  static ArchRule noRestOrJpaDependencies(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework.web..",
            "jakarta.ws.rs..",
            "javax.ws.rs..",
            "jakarta.persistence..",
            "org.hibernate..");
  }

  static ArchRule noMvcControllers(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + "..")
        .should()
        .beAnnotatedWith("org.springframework.stereotype.Controller");
  }

  static ArchRule noPackageCycles(String root) {
    return slices().matching(root + ".(*)..").should().beFreeOfCycles();
  }

  // Production code

  @Test
  void productionImportCoversEveryLayerAndNoTestClass() {
    assertThat(classes.stream().map(JavaClass::getPackageName).distinct())
        .contains(
            ROOT,
            ROOT + ".domain",
            ROOT + ".application",
            ROOT + ".application.port",
            ROOT + ".adapter.in",
            ROOT + ".adapter.out")
        .noneMatch(name -> name.startsWith(ROOT + ".architecture"));
  }

  @Test
  void layersDependInward() {
    domainDependsOnNoOuterLayer(ROOT).check(classes);
    applicationAndPortsDoNotDependOnAdapters(ROOT).check(classes);
    coreHasNoFrameworkDependencies(ROOT).check(classes);
    domainHasNoLogging(ROOT).check(classes);
    coreDoesNotUseSharedLoggingLibrary(ROOT).check(classes);
    inboundAdaptersDoNotDependOnOutboundAdapters(ROOT).check(classes);
    noPackageCycles(ROOT).check(classes);
  }

  @Test
  void persistenceAndTransportTypesStayInsideAdapters() {
    persistenceTypesStayInsideAdapters(ROOT).check(classes);
    transportTypesStayInsideAdapters(ROOT).check(classes);
  }

  @Test
  void serviceBoundaryHasNoForeignModuleJpaOrRest() {
    noForeignSumakImports(ROOT).check(classes);
    noRestOrJpaDependencies(ROOT).check(classes);
    noMvcControllers(ROOT).check(classes);
  }

  @Test
  void skeletonDeclaresEveryHexagonalPackage() {
    Path sources = Path.of("src", "main", "java", "ec", "gob", "sumak", "config");

    List.of("domain", "application", "port/in", "port/out", "adapter/in", "adapter/out")
        .forEach(
            layer ->
                assertTrue(
                    Files.isRegularFile(sources.resolve(layer).resolve("package-info.java")),
                    () -> "Missing package declaration for " + layer));
  }

  // Negative evidence: the same rules must fail on the violating fixtures

  @Test
  void layerRulesRejectViolations() {
    assertViolation(domainDependsOnNoOuterLayer(FIXTURES), "LeakyApplication>", LeakyDomain.class);
    assertViolation(
        applicationAndPortsDoNotDependOnAdapters(FIXTURES),
        "LeakyOutboundAdapter>",
        LeakyApplication.class);
    assertViolation(domainHasNoLogging(FIXTURES), "<org.slf4j.Logger>", LeakyDomain.class);
    assertViolation(
        inboundAdaptersDoNotDependOnOutboundAdapters(FIXTURES),
        "LeakyOutboundAdapter>",
        LeakyInboundAdapter.class);
    assertViolation(
        noPackageCycles(FIXTURES), "Cycle detected", LeakyDomain.class, LeakyApplication.class);
  }

  @Test
  void adapterOnlyRulesRejectViolations() {
    assertViolation(
        persistenceTypesStayInsideAdapters(FIXTURES),
        "<javax.sql.DataSource>",
        LeakyBootstrap.class);
    assertViolation(
        persistenceTypesStayInsideAdapters(FIXTURES),
        "<java.sql.Connection>",
        LeakyApplication.class);
    assertViolation(
        transportTypesStayInsideAdapters(FIXTURES), "<io.grpc.Status>", LeakyBootstrap.class);
    assertViolation(
        transportTypesStayInsideAdapters(FIXTURES),
        "<org.apache.kafka.common.KafkaException>",
        LeakyApplication.class);
    assertViolation(
        transportTypesStayInsideAdapters(FIXTURES),
        "<com.google.protobuf.Timestamp>",
        LeakyDomain.class);
  }

  @Test
  void serviceBoundaryRulesRejectViolations() {
    // From the fixtures root, the real Config domain plays the part of a foreign module.
    assertViolation(
        noForeignSumakImports(FIXTURES),
        "<ec.gob.sumak.config.domain.ConfigurationRuleStatus>",
        LeakyOutboundAdapter.class);
    assertViolation(
        noRestOrJpaDependencies(FIXTURES),
        "org.springframework.web.bind.annotation.RestController",
        LeakyRestController.class);
    assertViolation(noMvcControllers(FIXTURES), "LeakyController>", LeakyController.class);
  }

  private static void assertViolation(ArchRule rule, String evidence, Class<?>... fixtures) {
    var violating = new ClassFileImporter().importClasses(fixtures);
    assertThatThrownBy(() -> rule.check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(evidence);
  }
}
