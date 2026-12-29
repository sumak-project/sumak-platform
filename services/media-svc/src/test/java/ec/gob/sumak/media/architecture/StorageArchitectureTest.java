package ec.gob.sumak.media.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** SCRUM-372: the AWS SDK stays inside the S3 adapter; nothing else knows the vendor. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.media",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class StorageArchitectureTest {
  private static final String ROOT = "ec.gob.sumak.media";

  @ArchTest
  static final ArchRule AWS_SDK_ONLY_IN_THE_S3_ADAPTER =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.s3..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("software.amazon..");

  @ArchTest
  static final ArchRule S3_ADAPTER_IS_NOT_USED_DIRECTLY =
      noClasses()
          .that()
          .resideOutsideOfPackage(ROOT + ".adapter.out.s3..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage(ROOT + ".adapter.out.s3..");
}
