package ec.gob.sumak.bffadmin.identity;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SCRUM-69: deadlines are bounded. */
class IdentityBackendSettingsTest {

  @ParameterizedTest
  @ValueSource(strings = {"PT0S", "-PT1S", "PT5.001S"})
  void unboundedDeadlinesFailStartup(Duration deadline) {
    var valid = Duration.ofSeconds(1);

    assertThatThrownBy(() -> new IdentityBackend("localhost:1", deadline, valid))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new IdentityBackend("localhost:1", valid, deadline))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
