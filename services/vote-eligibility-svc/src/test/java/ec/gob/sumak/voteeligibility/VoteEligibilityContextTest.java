package ec.gob.sumak.voteeligibility;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VoteEligibilityContextTest {
  @Test
  void applicationClassIsPresent() {
    assertThat(VoteEligibilityServiceApplication.class).isNotNull();
  }
}
