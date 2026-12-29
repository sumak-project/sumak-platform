package ec.gob.sumak.votetally;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VoteTallyContextTest {
  @Test
  void applicationClassIsPresent() {
    assertThat(VoteTallyServiceApplication.class).isNotNull();
  }
}
