package ec.gob.sumak.identity.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.alwaysTrue;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleName;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.identity.architecture.fixtures.IdentityServiceApplication;
import ec.gob.sumak.identity.architecture.fixtures.application.LeakyApplication;
import ec.gob.sumak.identity.architecture.fixtures.domain.LeakyDomain;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.config.FixtureConfig;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory.LeakyAdapter;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory.LeakyController;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory.LeakyRestController;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.persistence.FixtureRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Hexagonal boundaries for identity-svc (sumak-hexagonal-service skill). Every rule takes the root
 * package it applies to, so the same rule checks the production code and, as negative evidence, the
 * violating classes in the {@code fixtures} test package. No rule may pass on an empty selection.
 *
 * <p>The JPA rule has no fixture: no JPA library is on the classpath.
 */
class HexagonalArchitectureTest {

  private static final String ROOT = "ec.gob.sumak.identity";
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
        .resideInAnyPackage(root + ".application..", root + ".infrastructure..");
  }

  static ArchRule applicationDoesNotDependOnInfrastructure(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + ".application..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage(root + ".infrastructure..");
  }

  static ArchRule coreHasNoFrameworkTransportOrPersistenceDependencies(String root) {
    return noClasses()
        .that()
        .resideInAnyPackage(root + ".domain..", root + ".application..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework..",
            "jakarta.persistence..",
            "org.hibernate..",
            "jakarta.jms..",
            "org.apache.kafka..",
            "com.fasterxml.jackson..",
            "io.grpc..",
            "com.google.protobuf..",
            "com.google.rpc..",
            "ec.gob.sumak.contracts..",
            "com.nimbusds..",
            "java.sql..",
            "javax.sql..",
            "org.slf4j..",
            "io.micrometer..",
            "io.opentelemetry..",
            "ec.gob.sumak.observability..");
  }

  static ArchRule grpcRuntimeStaysInGrpcAdapterAndWiring(String root) {
    return librariesConfinedTo(root, List.of("grpc", "config"), "io.grpc..");
  }

  static ArchRule contractMessagesStayInGrpcAdapter(String root) {
    return librariesConfinedTo(
        root,
        List.of("grpc"),
        "com.google.protobuf..",
        "com.google.rpc..",
        "ec.gob.sumak.contracts..");
  }

  static ArchRule joseLibraryStaysInOidcAdapter(String root) {
    return librariesConfinedTo(root, List.of("oidc"), "com.nimbusds..");
  }

  static ArchRule springSecurityStaysInOidcAdapterAndWiring(String root) {
    return librariesConfinedTo(root, List.of("oidc", "config"), "org.springframework.security..");
  }

  static ArchRule kafkaStaysInMessagingAdapter(String root) {
    return librariesConfinedTo(root, List.of("messaging"), "org.apache.kafka..");
  }

  static ArchRule jdbcStaysInPersistenceAdapter(String root) {
    return librariesConfinedTo(root, List.of("persistence"), "java.sql..");
  }

  static ArchRule dataSourceStaysInPersistenceAdapterAndWiring(String root) {
    return librariesConfinedTo(root, List.of("persistence", "config"), "javax.sql..");
  }

  /** Only the wiring may reach other adapters; every adapter may use telemetry. */
  static ArchRule adaptersDependOnlyOnTelemetry(String root) {
    return slices()
        .matching(root + ".infrastructure.(*)..")
        .should()
        .notDependOnEachOther()
        .ignoreDependency(resideInAPackage(root + ".infrastructure.config.."), alwaysTrue())
        .ignoreDependency(alwaysTrue(), resideInAPackage(root + ".infrastructure.telemetry.."));
  }

  static ArchRule nothingDependsOnWiringOrBootstrap(String root) {
    var wiring = resideInAPackage(root + ".infrastructure.config..");
    var bootstrap = resideInAPackage(root).and(simpleName("IdentityServiceApplication"));
    return noClasses()
        .that(resideOutsideOfPackages(root + ".infrastructure.config..").and(not(bootstrap)))
        .should()
        .dependOnClassesThat(wiring.or(bootstrap));
  }

  static ArchRule noForeignSumakImports(String root) {
    return noClasses()
        .should()
        .dependOnClassesThat(
            resideInAPackage("ec.gob.sumak..")
                .and(
                    resideOutsideOfPackages(
                        root + "..",
                        "ec.gob.sumak.contracts..",
                        // Technical library without domain types (SCRUM-184).
                        "ec.gob.sumak.logging..",
                        "ec.gob.sumak.observability..",
                        // Technical library without domain types (SCRUM-355).
                        "ec.gob.sumak.resilience..")));
  }

  static ArchRule noJpa(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("jakarta.persistence..", "org.hibernate..");
  }

  static ArchRule noRestDependencies(String root) {
    return noClasses()
        .that()
        .resideInAPackage(root + "..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("org.springframework.web..", "jakarta.ws.rs..", "javax.ws.rs..");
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

  private static ArchRule librariesConfinedTo(
      String root, List<String> adapters, String... libraries) {
    var allowed =
        adapters.stream()
            .map(adapter -> root + ".infrastructure." + adapter + "..")
            .toArray(String[]::new);
    return noClasses()
        .that()
        .resideOutsideOfPackages(allowed)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(libraries);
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
            ROOT + ".infrastructure.config",
            ROOT + ".infrastructure.directory",
            ROOT + ".infrastructure.grpc",
            ROOT + ".infrastructure.messaging",
            ROOT + ".infrastructure.oidc",
            ROOT + ".infrastructure.persistence",
            ROOT + ".infrastructure.telemetry")
        .noneMatch(name -> name.startsWith(ROOT + ".architecture"));
  }

  @Test
  void layersDependInward() {
    domainDependsOnNoOuterLayer(ROOT).check(classes);
    applicationDoesNotDependOnInfrastructure(ROOT).check(classes);
    coreHasNoFrameworkTransportOrPersistenceDependencies(ROOT).check(classes);
    noPackageCycles(ROOT).check(classes);
  }

  @Test
  void librariesStayInTheirAdapters() {
    grpcRuntimeStaysInGrpcAdapterAndWiring(ROOT).check(classes);
    contractMessagesStayInGrpcAdapter(ROOT).check(classes);
    joseLibraryStaysInOidcAdapter(ROOT).check(classes);
    springSecurityStaysInOidcAdapterAndWiring(ROOT).check(classes);
    kafkaStaysInMessagingAdapter(ROOT).check(classes);
    jdbcStaysInPersistenceAdapter(ROOT).check(classes);
    dataSourceStaysInPersistenceAdapterAndWiring(ROOT).check(classes);
  }

  @Test
  void adaptersAndWiringAreIsolated() {
    adaptersDependOnlyOnTelemetry(ROOT).check(classes);
    nothingDependsOnWiringOrBootstrap(ROOT).check(classes);
  }

  @Test
  void serviceBoundaryHasNoForeignModuleJpaOrRest() {
    noForeignSumakImports(ROOT).check(classes);
    noJpa(ROOT).check(classes);
    noRestDependencies(ROOT).check(classes);
    noMvcControllers(ROOT).check(classes);
  }

  // Negative evidence: the same rules must fail on the violating fixtures

  @Test
  void layerRulesRejectViolations() {
    assertViolation(domainDependsOnNoOuterLayer(FIXTURES), "LeakyApplication>", LeakyDomain.class);
    assertViolation(
        applicationDoesNotDependOnInfrastructure(FIXTURES),
        "FixtureConfig>",
        LeakyApplication.class);
    assertViolation(
        coreHasNoFrameworkTransportOrPersistenceDependencies(FIXTURES),
        "<org.slf4j.Logger>",
        LeakyDomain.class);
    assertViolation(
        coreHasNoFrameworkTransportOrPersistenceDependencies(FIXTURES),
        "<javax.sql.DataSource>",
        LeakyApplication.class);
    assertViolation(
        noPackageCycles(FIXTURES), "Cycle detected", LeakyDomain.class, LeakyApplication.class);
  }

  @Test
  void libraryRulesRejectViolations() {
    var adapter = LeakyAdapter.class;
    assertViolation(grpcRuntimeStaysInGrpcAdapterAndWiring(FIXTURES), "<io.grpc.Status>", adapter);
    assertViolation(
        contractMessagesStayInGrpcAdapter(FIXTURES), "<com.google.protobuf.Timestamp>", adapter);
    assertViolation(
        joseLibraryStaysInOidcAdapter(FIXTURES), "<com.nimbusds.jose.JWSAlgorithm>", adapter);
    assertViolation(
        springSecurityStaysInOidcAdapterAndWiring(FIXTURES),
        "<org.springframework.security.oauth2.jwt.Jwt>",
        adapter);
    assertViolation(
        kafkaStaysInMessagingAdapter(FIXTURES),
        "<org.apache.kafka.common.KafkaException>",
        adapter);
    assertViolation(jdbcStaysInPersistenceAdapter(FIXTURES), "<java.sql.Connection>", adapter);
    assertViolation(
        dataSourceStaysInPersistenceAdapterAndWiring(FIXTURES), "<javax.sql.DataSource>", adapter);
  }

  @Test
  void isolationRulesRejectViolations() {
    assertViolation(
        adaptersDependOnlyOnTelemetry(FIXTURES),
        "FixtureRepository>",
        LeakyAdapter.class,
        FixtureRepository.class);
    assertViolation(
        nothingDependsOnWiringOrBootstrap(FIXTURES),
        "FixtureConfig>",
        LeakyAdapter.class,
        FixtureConfig.class);
    assertViolation(
        nothingDependsOnWiringOrBootstrap(FIXTURES),
        "IdentityServiceApplication>",
        LeakyAdapter.class,
        IdentityServiceApplication.class);
  }

  @Test
  void serviceBoundaryRulesRejectViolations() {
    // From the fixtures root, the real Identity domain plays the part of a foreign module.
    assertViolation(
        noForeignSumakImports(FIXTURES),
        "<ec.gob.sumak.identity.domain.AccountStatus>",
        LeakyAdapter.class);
    assertViolation(
        noRestDependencies(FIXTURES),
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
