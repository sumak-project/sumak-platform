package ec.gob.sumak.engagement.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Meetings keep reads and writes apart inside the application: the query service and the catalog
 * port never reach a write port, and the command services never read through the catalog.
 */
@AnalyzeClasses(
    packages = "ec.gob.sumak.engagement",
    importOptions = {ImportOption.DoNotIncludeTests.class, ImportOption.DoNotIncludeJars.class})
class MeetingCqrsTest {
  private static final String PORTS = "ec.gob.sumak.engagement.application.port.";

  @ArchTest
  static final ArchRule QUERY_SERVICE_USES_NO_WRITE_PORT =
      noClasses()
          .that()
          .haveSimpleName("MeetingQueryService")
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "MeetingRepository")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "MeetingAttendance")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "EventOutbox")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "IdempotencyStore")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "UnitOfWork");

  @ArchTest
  static final ArchRule COMMAND_SERVICES_DO_NOT_READ_THROUGH_THE_CATALOG =
      noClasses()
          .that()
          .haveSimpleNameEndingWith("MeetingService")
          .and()
          .doNotHaveSimpleName("MeetingQueryService")
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "MeetingCatalog");

  @ArchTest
  static final ArchRule CATALOG_ADAPTER_USES_NO_WRITE_PORT =
      noClasses()
          .that()
          .haveSimpleName("PostgresMeetingCatalog")
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "MeetingRepository")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(PORTS + "MeetingAttendance");
}
