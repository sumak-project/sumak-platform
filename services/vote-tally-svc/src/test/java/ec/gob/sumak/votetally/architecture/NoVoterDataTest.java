package ec.gob.sumak.votetally.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Tally never touches voter identity or the urna (ADR-0013): it has no dependency on the ballot or
 * eligibility services' code, and no HTTP client or message broker in this slice.
 */
@AnalyzeClasses(
    packages = "ec.gob.sumak.votetally",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class NoVoterDataTest {
  @ArchTest
  static final ArchRule NO_OTHER_SERVICE_PACKAGES =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "ec.gob.sumak.voteballot..",
              "ec.gob.sumak.voteeligibility..",
              "ec.gob.sumak.identity..",
              "ec.gob.sumak.contracts.voteballot..",
              "ec.gob.sumak.contracts.identity..");
}
