package ec.gob.sumak.engagement.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** The content domain models no citizen identity, credential or location. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.engagement",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class NoPersonalDataTest {
  private static final String SENSITIVE =
      "(?i).*(cedula|document|nationalid|fullname|firstname|lastname|birth|latitude|longitude|gps"
          + "|jwt|subject|password|secret|pseudonym|photo|exif|ballot).*";

  @ArchTest
  static final ArchRule NO_PERSONAL_DATA_FIELDS =
      fields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAnyPackage(
              "ec.gob.sumak.engagement.domain..", "ec.gob.sumak.engagement.application..")
          .should()
          .haveNameNotMatching(SENSITIVE);
}
