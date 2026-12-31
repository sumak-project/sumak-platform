package ec.gob.sumak.engagement;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EngagementContextTest {
  @Test
  void applicationClassIsPresent() {
    assertThat(EngagementServiceApplication.class).isNotNull();
  }
}
