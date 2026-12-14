package ec.gob.sumak.citizen.architecture;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Hexagonal boundaries for citizen-profile-svc. Every rule takes the root package it applies to. A
 * negative check proves a rule fails on a violating class (no rule may pass on an empty selection).
 */
class HexagonalArchitectureTest {

  private static final String ROOT = "ec.gob.sumak.citizen";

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

  /** Kafka clients are confined to the Kafka adapters (SCRUM-219 inbound, SCRUM-220 outbound). */
  static ArchRule kafkaTypesStayInKafkaAdapter(String root) {
    return noClasses()
        .that()
        .resideOutsideOfPackages(root + ".adapter.in.kafka..", root + ".adapter.out.kafka..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("org.apache.kafka..");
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
            ROOT + ".adapter.in.kafka",
            ROOT + ".adapter.out",
            ROOT + ".adapter.out.kafka")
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
    kafkaTypesStayInKafkaAdapter(ROOT).check(classes);
  }

  @Test
  void serviceBoundaryHasNoForeignModuleJpaOrRest() {
    noForeignSumakImports(ROOT).check(classes);
    noRestOrJpaDependencies(ROOT).check(classes);
    noMvcControllers(ROOT).check(classes);
  }

  @Test
  void everyHexagonalPackageIsDeclared() {
    Path sources = Path.of("src", "main", "java", "ec", "gob", "sumak", "citizen");

    List.of(
            "domain",
            "application",
            "application/port",
            "adapter/in",
            "adapter/in/kafka",
            "adapter/out",
            "adapter/out/kafka")
        .forEach(
            layer ->
                assertTrue(
                    Files.isRegularFile(sources.resolve(layer).resolve("package-info.java")),
                    () -> "Missing package declaration for " + layer));
  }

  /** A rule must fail on a violating class, otherwise it could be passing on an empty selection. */
  @Test
  void rulesRejectAViolatingClass() {
    var violating = new ClassFileImporter().importClasses(LeakyDomain.class);
    assertThatThrownBy(
            () ->
                noClasses()
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage(ROOT + ".application..")
                    .check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("LeakyDomain");
  }

  @Test
  void kafkaRuleRejectsAViolatingClass() {
    var violating = new ClassFileImporter().importClasses(LeakyKafka.class);
    assertThatThrownBy(() -> kafkaTypesStayInKafkaAdapter(ROOT).check(violating))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("LeakyKafka");
  }

  /**
   * Stand-in class outside the Kafka adapter that uses a Kafka type, only for the negative check.
   */
  public static final class LeakyKafka {
    org.apache.kafka.common.TopicPartition leak;
  }

  /** Stand-in domain class that depends on an application type, only for the negative check. */
  public static final class LeakyDomain {
    ec.gob.sumak.citizen.application.ApplyOutcome leak;
  }
}
