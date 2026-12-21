package ec.gob.sumak.servicesupport.arch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import ec.gob.sumak.servicesupport.arch.fixtures.application.OverloadedService;
import ec.gob.sumak.servicesupport.arch.fixtures.application.port.FatPort;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Each rule must fail on a violating class, otherwise it could pass on an empty selection. */
class SolidArchRulesTest {

  private static final String ROOT = "ec.gob.sumak.servicesupport.arch.fixtures";

  private final JavaClasses fixtures =
      new ClassFileImporter().importClasses(FatPort.class, OverloadedService.class);

  @Test
  void rejectsAFatPort() {
    assertThatThrownBy(() -> SolidArchRules.portsAreSegregated(ROOT).check(fixtures))
        .hasMessageContaining("FatPort has 10 instance methods");
  }

  @Test
  void rejectsAServiceWithTooManyDependencies() {
    assertThatThrownBy(
            () -> SolidArchRules.servicesHaveFewDependencies(ROOT, Set.of()).check(fixtures))
        .hasMessageContaining("OverloadedService has 10 constructor dependencies");
  }

  @Test
  void acceptsARecordedExemption() {
    SolidArchRules.servicesHaveFewDependencies(ROOT, Set.of("OverloadedService")).check(fixtures);
  }

  @Test
  void rejectsAServiceWithTooManyPublicMethods() {
    assertThatThrownBy(() -> SolidArchRules.servicesHaveFewPublicMethods(ROOT).check(fixtures))
        .hasMessageContaining("OverloadedService has 5 public methods");
  }

  @Test
  void rejectsAnUnsupportedOperation() {
    assertThatThrownBy(() -> SolidArchRules.noUnsupportedOperations(ROOT).check(fixtures))
        .hasMessageContaining("OverloadedService");
  }
}
