package ec.gob.sumak.ballot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BallotContextTest {
  @Test
  void applicationClassIsPresent() {
    assertThat(VoteBallotServiceApplication.class).isNotNull();
  }
}
