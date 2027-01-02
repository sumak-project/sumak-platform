package ec.gob.sumak.bffadmin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A BFF owns no data, no domain and no business REST. */
class BoundaryTest {
  private static final String ROOT = "ec.gob.sumak.bffadmin";
  private static JavaClasses classes;

  @BeforeAll
  static void importClasses() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);
  }

  @Test
  void hasNoDatabaseOrPersistence() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "java.sql..",
            "javax.sql..",
            "jakarta.persistence..",
            "org.hibernate..",
            "org.springframework.jdbc..",
            "org.springframework.data..",
            "org.flywaydb..",
            "software.amazon.awssdk.services.dynamodb..")
        .check(classes);
  }

  @Test
  void doesNotDependOnAServiceDomain() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "ec.gob.sumak.identity..",
            "ec.gob.sumak.config..",
            "ec.gob.sumak.incident..",
            "ec.gob.sumak.geo..",
            "ec.gob.sumak.budget..",
            "ec.gob.sumak.works..",
            "ec.gob.sumak.media..",
            "ec.gob.sumak.voteeligibility..",
            "ec.gob.sumak.engagement..")
        .check(classes);
  }

  @Test
  void hasNoBusinessRestControllers() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "org.springframework.web.bind.annotation..", "jakarta.ws.rs..", "javax.ws.rs..")
        .check(classes);
  }

  @Test
  void noPackageCycles() {
    slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
  }
}
