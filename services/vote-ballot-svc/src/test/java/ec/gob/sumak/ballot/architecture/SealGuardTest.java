package ec.gob.sumak.ballot.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import ec.gob.sumak.ballot.application.port.SealRepository;
import java.time.Instant;

/**
 * SCRUM-409: the seal path stays anonymous, deterministic and behind ports. No voter identity in
 * the core, no wall clock reads outside the injected clock, and writes only through adapters.
 */
@AnalyzeClasses(
    packages = "ec.gob.sumak.ballot",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class SealGuardTest {
  private static final String ROOT = "ec.gob.sumak.ballot";
  private static final String IDENTITY =
      "(?i).*(cedula|citizen|voter|elector|nationalid|fullname|jwt|subject|actor|pseudonym"
          + "|latitude|longitude|gps|ipaddress|trace_?id|span_?id).*";

  @ArchTest
  static final ArchRule NO_IDENTITY_FIELDS_IN_THE_CORE =
      fields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .haveNameNotMatching(IDENTITY);

  @ArchTest
  static final ArchRule CORE_NEVER_READS_THE_WALL_CLOCK =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .callMethod(Instant.class, "now")
          .orShould()
          .callMethod(System.class, "currentTimeMillis");

  @ArchTest
  static final ArchRule SEAL_STORE_IS_IMPLEMENTED_ONLY_BY_ADAPTERS =
      classes()
          .that()
          .areAssignableTo(SealRepository.class)
          .and()
          .areNotInterfaces()
          .should()
          .resideInAPackage(ROOT + ".adapter.out..");

  /** Read ports never mutate: the command side owns every write (CQRS, ADR-0014). */
  @ArchTest
  static final ArchRule READ_PORTS_DO_NOT_MUTATE =
      methods()
          .that()
          .areDeclaredInClassesThat()
          .haveSimpleNameEndingWith("Reader")
          .and()
          .areDeclaredInClassesThat()
          .resideInAPackage(ROOT + ".application.port..")
          .should()
          .haveNameNotMatching("(add|save|update|delete|insert|mark|register|seal|write).*");
}
