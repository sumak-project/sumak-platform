package ec.gob.sumak.budget.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** SCRUM-363: the read model core is framework free and the backend SDK stays in its adapter. */
@AnalyzeClasses(
    packages = "ec.gob.sumak.budget",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class ReadModelArchitectureTest {
  private static final String QUERY = "ec.gob.sumak.budget.query";

  @ArchTest
  static final ArchRule READ_CORE_IS_FRAMEWORK_FREE =
      noClasses()
          .that()
          .resideInAPackage(QUERY)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "software.amazon..",
              "org.springframework..",
              "org.apache.kafka..",
              "io.grpc..",
              QUERY + ".dynamodb..",
              QUERY + ".kafka..");

  @ArchTest
  static final ArchRule AWS_SDK_ONLY_IN_THE_DYNAMODB_ADAPTER =
      noClasses()
          .that()
          .resideOutsideOfPackage(QUERY + ".dynamodb..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("software.amazon.awssdk..");

  @ArchTest
  static final ArchRule DYNAMODB_ADAPTER_DOES_NOT_USE_KAFKA =
      noClasses()
          .that()
          .resideInAPackage(QUERY + ".dynamodb..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(QUERY + ".kafka..", "org.apache.kafka..");

  @ArchTest
  static final ArchRule KAFKA_ADAPTER_DOES_NOT_USE_DYNAMODB =
      noClasses()
          .that()
          .resideInAPackage(QUERY + ".kafka..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(QUERY + ".dynamodb..", "software.amazon..");
}
