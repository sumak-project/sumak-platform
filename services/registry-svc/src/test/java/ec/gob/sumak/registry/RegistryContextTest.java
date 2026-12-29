package ec.gob.sumak.registry;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RegistryContextTest {
  @Test
  void applicationClassIsPresent() {
    assertThat(RegistryServiceApplication.class).isNotNull();
  }
}
