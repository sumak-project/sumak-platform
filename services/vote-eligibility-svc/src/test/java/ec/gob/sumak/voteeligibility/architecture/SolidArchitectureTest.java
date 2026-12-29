package ec.gob.sumak.voteeligibility.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import ec.gob.sumak.servicesupport.arch.SolidArchRules;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SolidArchitectureTest {

  private static final String ROOT = "ec.gob.sumak.voteeligibility";

  private final JavaClasses classes =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
          .importPackages(ROOT);

  @Test
  void productionCodeFollowsTheSolidRules() {
    SolidArchRules.portsAreSegregated(ROOT).check(classes);
    // The scaffold has no application services or inbound adapters yet: empty selections are
    // allowed.
    SolidArchRules.servicesHaveFewDependencies(ROOT, Set.of())
        .allowEmptyShould(true)
        .check(classes);
    SolidArchRules.servicesHaveFewPublicMethods(ROOT).allowEmptyShould(true).check(classes);
    SolidArchRules.noUnsupportedOperations(ROOT).check(classes);
  }
}
