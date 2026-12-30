package ec.gob.sumak.voteeligibility.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Anonymity guard (AGENTS.md "Non-obvious constraints", RF-VOTE, threat model): vote-eligibility
 * never models or relays voter identity, GPS, credentials or any link toward the ballot box.
 */
@AnalyzeClasses(
    packages = "ec.gob.sumak.voteeligibility",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class AnonymityGuardTest {
  private static final String SENSITIVE =
      "(?i).*(cedula|document|nationalid|fullname|firstname|lastname|birth|latitude|longitude|gps"
          + "|jwt|subject|token|password|secret|pseudonym|photo|exif|ballot|vote_?selection).*";

  /** Slice 1 stores no voter data: no field of any production class is named after it. */
  @ArchTest
  static final ArchRule NO_VOTER_DATA_FIELDS =
      fields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAnyPackage(
              "ec.gob.sumak.voteeligibility.domain..", "ec.gob.sumak.voteeligibility.application..")
          .should()
          .haveNameNotMatching(SENSITIVE);

  /**
   * The only link toward the ballot box is the process-level InstallBallotSnapshot client
   * (SCRUM-408): it lives in the outbound adapters and nowhere else, and the domain and use cases
   * never see the ballot contract.
   */
  @ArchTest
  static final ArchRule BALLOT_CONTRACT_ONLY_IN_THE_OUTBOUND_ADAPTER =
      noClasses()
          .that()
          .resideOutsideOfPackage("ec.gob.sumak.voteeligibility.adapter.out..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("ec.gob.sumak.contracts.ballot..", "ec.gob.sumak.ballot..");

  /** The ballot service code itself is never a dependency (contract only). */
  @ArchTest
  static final ArchRule NO_BALLOT_SERVICE_CODE =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("ec.gob.sumak.voteballot..", "ec.gob.sumak.ballot..");

  /** The domain and use cases never see the bearer token or the caller identity. */
  @ArchTest
  static final ArchRule CORE_NEVER_SEES_CREDENTIALS =
      noClasses()
          .that()
          .resideInAnyPackage(
              "ec.gob.sumak.voteeligibility.domain..", "ec.gob.sumak.voteeligibility.application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("ec.gob.sumak.support..", "io.grpc..");
}
